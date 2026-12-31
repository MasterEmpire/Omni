package com.omni.plugin.browser.models

/**
 * Client-Side SDK Runtime & Starter Playbook Template for Omni Studio Lab.
 * Formatted with string concatenation to completely avoid Conduit IDE ${} variable expansion.
 */
val OMNI_STUDIO_LAB_CLIENT_SCRIPT = """
(function() {
    if (window.Omni) return;
    const callbacks = new Map();

    window.__omniRpcResolve = function(id, data) {
        const cb = callbacks.get(id);
        if (cb) {
            callbacks.delete(id);
            cb.resolve(data);
        }
    };

    window.__omniRpcReject = function(id, errorMsg) {
        const cb = callbacks.get(id);
        if (cb) {
            callbacks.delete(id);
            cb.reject(new Error(errorMsg));
        }
    };

    window.__omniRpcProgress = function(id, data) {
        const cb = callbacks.get(id);
        if (cb && typeof cb.onProgress === 'function') {
            if (data && data.__isDelta) {
                if (data.dt) cb.thoughtsAcc += data.dt;
                if (data.do) cb.outputAcc += data.do;
                cb.onProgress({
                    thoughts: cb.thoughtsAcc,
                    output: cb.outputAcc,
                    deltaThoughts: data.dt || '',
                    deltaOutput: data.do || '',
                    isFirst: !!data.isFirst
                });
            } else {
                cb.onProgress(data);
            }
        }
    };

    window.__omniRpcInput = function(id, prompt) {
        const cb = callbacks.get(id);
        if (cb && typeof cb.onInput === 'function') {
            cb.onInput(prompt, function(val) {
                if (window.__OmniStudioLabBridge && window.__OmniStudioLabBridge.pythonProvideInput) {
                    window.__OmniStudioLabBridge.pythonProvideInput(id, String(val || ''));
                }
            });
        }
    };

    function rpcCall(method, args, onProgress, onInput) {
        return new Promise((resolve, reject) => {
            if (!window.__OmniStudioLabBridge) {
                return reject(new Error("OmniStudioLabBridge is not attached to this tab"));
            }
            const id = 'call_' + Date.now() + '_' + Math.random().toString(36).substr(2, 6);
            callbacks.set(id, { resolve, reject, onProgress, onInput, thoughtsAcc: '', outputAcc: '' });
            try {
                window.__OmniStudioLabBridge[method](id, ...(args || []));
            } catch(e) {
                callbacks.delete(id);
                reject(e);
            }
        });
    }

    window.Omni = {
        profiles: {
            list: function() {
                return rpcCall('profilesList', []);
            }
        },
        studio: {
            createSession: function(opts) {
                opts = opts || {};
                var profile = opts.profile || opts.profileId || 'default';
                var model = opts.model || '';
                var bootPromise = (window.__OmniStudioLabBridge && window.__OmniStudioLabBridge.studioCreateSessionWithOpts)
                    ? rpcCall('studioCreateSessionWithOpts', [JSON.stringify(opts)])
                    : rpcCall('studioCreateSession', [profile, model]);
                return bootPromise.then(function(res) {
                    var sId = res.sessionId;
                    var resolvedProf = res.profileId || profile;
                    return {
                        id: sId,
                        profile: resolvedProf,
                        configure: function(configOpts) {
                            return rpcCall('studioConfigureSession', [sId, JSON.stringify(configOpts || {})]);
                        },
                        send: function(turnOpts, onProgress) {
                            return rpcCall('studioSendSessionTurn', [sId, JSON.stringify(turnOpts || {})], onProgress);
                        },
                        swapThread: function(swapOpts) {
                            return rpcCall('studioSwapThreadSession', [sId, JSON.stringify(swapOpts || {})]);
                        },
                        exportThread: function() {
                            return rpcCall('studioExportThreadSession', [sId]);
                        },
                        setSystemPrompt: function(sysPrompt) {
                            return rpcCall('studioSetSystemPromptSession', [sId, String(sysPrompt || '')]);
                        },
                        newChat: function() {
                            return rpcCall('studioNewChatSession', [sId]);
                        },
                        close: function() {
                            return rpcCall('studioCloseSession', [sId]);
                        }
                    };
                });
            },
            init: function(profileId, model) {
                return rpcCall('studioInit', [profileId || 'default', model || '']);
            },
            configure: function(opts) {
                return rpcCall('studioConfigure', [JSON.stringify(opts || {})]);
            },
            send: function(opts, onProgress) {
                return rpcCall('studioSendTurn', [JSON.stringify(opts || {})], onProgress);
            },
            abort: function() {
                if (window.__OmniStudioLabBridge) window.__OmniStudioLabBridge.studioAbort();
            },
            close: function() {
                if (window.__OmniStudioLabBridge) window.__OmniStudioLabBridge.studioClose();
            }
,
            openVisibleTab: function(opts) {
                return rpcCall('studioOpenThreadInTab', [JSON.stringify(opts || {})]);
            }
        },
        chatgpt: {
            createSession: function(opts) {
                opts = opts || {};
                var profile = opts.profile || opts.profileId || 'default';
                var model = opts.model || '';
                var temporaryChat = !!opts.temporaryChat;
                return rpcCall('gptCreateSession', [profile, model, temporaryChat]).then(function(res) {
                    var sId = res.sessionId;
                    var resolvedProf = res.profileId || profile;
                    return {
                        id: sId,
                        profile: resolvedProf,
                        configure: function(configOpts) {
                            return rpcCall('gptConfigureSession', [sId, JSON.stringify(configOpts || {})]);
                        },
                        send: function(turnOpts, onProgress) {
                            return rpcCall('gptSendSessionTurn', [sId, JSON.stringify(turnOpts || {})], onProgress);
                        },
                        newChat: function(newChatOpts) {
                            var tc = (newChatOpts && typeof newChatOpts.temporaryChat === 'boolean') ? String(newChatOpts.temporaryChat) : 'null';
                            return rpcCall('gptNewChatSession', [sId, tc]);
                        },
                        close: function() {
                            return rpcCall('gptCloseSession', [sId]);
                        }
                    };
                });
            },
            init: function(profileId, model, temporaryChat) {
                return rpcCall('gptInit', [profileId || 'default', model || '', !!temporaryChat]);
            },
            configure: function(opts) {
                return rpcCall('gptConfigure', [JSON.stringify(opts || {})]);
            },
            send: function(opts, onProgress) {
                return rpcCall('gptSendTurn', [JSON.stringify(opts || {})], onProgress);
            },
            newChat: function(opts) {
                var tc = (opts && typeof opts.temporaryChat === 'boolean') ? String(opts.temporaryChat) : 'null';
                return rpcCall('gptNewChat', [tc]);
            },
            abort: function() {
                if (window.__OmniStudioLabBridge) window.__OmniStudioLabBridge.gptAbort();
            },
            close: function() {
                if (window.__OmniStudioLabBridge) window.__OmniStudioLabBridge.gptClose();
            }
        },
        gemini: {
            createSession: function(opts) {
                opts = opts || {};
                var profile = opts.profile || opts.profileId || 'default';
                var model = opts.model || '';
                var temporaryChat = !!opts.temporaryChat;
                return rpcCall('geminiCreateSession', [profile, model, temporaryChat]).then(function(res) {
                    var sId = res.sessionId;
                    var resolvedProf = res.profileId || profile;
                    return {
                        id: sId,
                        profile: resolvedProf,
                        configure: function(configOpts) {
                            return rpcCall('geminiConfigureSession', [sId, JSON.stringify(configOpts || {})]);
                        },
                        send: function(turnOpts, onProgress) {
                            return rpcCall('geminiSendSessionTurn', [sId, JSON.stringify(turnOpts || {})], onProgress);
                        },
                        newChat: function(newChatOpts) {
                            var tc = (newChatOpts && typeof newChatOpts.temporaryChat === 'boolean') ? String(newChatOpts.temporaryChat) : 'null';
                            return rpcCall('geminiNewChatSession', [sId, tc]);
                        },
                        close: function() {
                            return rpcCall('geminiCloseSession', [sId]);
                        }
                    };
                });
            },
            init: function(profileId, model, temporaryChat) {
                return rpcCall('geminiInit', [profileId || 'default', model || '', !!temporaryChat]);
            },
            configure: function(opts) {
                return rpcCall('geminiConfigure', [JSON.stringify(opts || {})]);
            },
            send: function(opts, onProgress) {
                return rpcCall('geminiSendTurn', [JSON.stringify(opts || {})], onProgress);
            },
            newChat: function(opts) {
                var tc = (opts && typeof opts.temporaryChat === 'boolean') ? String(opts.temporaryChat) : 'null';
                return rpcCall('geminiNewChat', [tc]);
            },
            abort: function() {
                if (window.__OmniStudioLabBridge) window.__OmniStudioLabBridge.geminiAbort();
            },
            close: function() {
                if (window.__OmniStudioLabBridge) window.__OmniStudioLabBridge.geminiClose();
            }
        },
        python: {
            run: function(code, onProgress, onInput) {
                return rpcCall('pythonRun', [code], onProgress, onInput);
            },
            provideInput: function(callId, value) {
                if (window.__OmniStudioLabBridge && window.__OmniStudioLabBridge.pythonProvideInput) {
                    window.__OmniStudioLabBridge.pythonProvideInput(callId, String(value || ''));
                }
            }
        },
        ide: {
            pullFiles: function(project, files) {
                return rpcCall('idePullFiles', [project, JSON.stringify(files || [])]);
            },
            commitCxp: function(xml) {
                return rpcCall('ideCommitCxp', [xml]);
            }
        },
        fs: {
            read: function(path) {
                return rpcCall('fsRead', [path]);
            },
            write: function(path, content) {
                return rpcCall('fsWrite', [path, content]);
            },
            list: function(path) {
                return rpcCall('fsList', [path]);
            }
        },
        wakeLock: {
            acquire: function(tag) {
                return rpcCall('wakeLockAcquire', [tag || 'StudioLab']);
            },
            release: function() {
                return rpcCall('wakeLockRelease', []);
            }
        },
        screen: {
            keepAwake: function(enabled) {
                return rpcCall('screenKeepAwake', [!!enabled]);
            },
            setNightDimmer: function(enabled, statusText) {
                return rpcCall('nightDimmerSet', [!!enabled, String(statusText || '')]);
            },
            updateNightDimmer: function(statusText) {
                if (window.__OmniStudioLabBridge && window.__OmniStudioLabBridge.nightDimmerUpdate) {
                    window.__OmniStudioLabBridge.nightDimmerUpdate(String(statusText || ''));
                }
            }
        },
        overlay: {
            canDraw: function() {
                if (window.__OmniStudioLabBridge && window.__OmniStudioLabBridge.canDrawOverlays) {
                    return !!window.__OmniStudioLabBridge.canDrawOverlays();
                }
                return false;
            },
            request: function() {
                if (window.__OmniStudioLabBridge && window.__OmniStudioLabBridge.requestOverlayPermission) {
                    window.__OmniStudioLabBridge.requestOverlayPermission();
                }
            }
        },
        toast: function(msg) {
            if (window.__OmniStudioLabBridge) window.__OmniStudioLabBridge.toast(String(msg));
        },
        vibrate: function(ms) {
            if (window.__OmniStudioLabBridge) window.__OmniStudioLabBridge.vibrate(Number(ms) || 50);
        },
        copy: function(text) {
            if (window.__OmniStudioLabBridge) window.__OmniStudioLabBridge.copyToClipboard(String(text));
        },
        getClipboard: function() {
            if (window.__OmniStudioLabBridge) return window.__OmniStudioLabBridge.getClipboardText();
            return "";
        }
,
        browser: {
            openTab: function(url, profileId) {
                if (window.__OmniStudioLabBridge && window.__OmniStudioLabBridge.browserOpenTab) {
                    window.__OmniStudioLabBridge.browserOpenTab(String(url || ''), String(profileId || ''));
                    return true;
                }
                return false;
            }
        },
        webAgent: {
            createSession: function(opts) {
                opts = opts || {};
                return rpcCall('webAgentCreateSession', [JSON.stringify(opts)]).then(function(res) {
                    var sId = res.sessionId;
                    var resolvedProf = res.profileId || opts.profile || 'default';
                    return {
                        id: sId,
                        profile: resolvedProf,
                        navigate: function(url, timeoutMs) {
                            return rpcCall('webAgentNavigate', [sId, String(url || ''), Number(timeoutMs || 20000)]);
                        },
                        observe: function(obsOpts) {
                            return rpcCall('webAgentObserve', [sId, JSON.stringify(obsOpts || {})]);
                        },
                        act: function(actionObj) {
                            return rpcCall('webAgentAct', [sId, JSON.stringify(actionObj || {})]);
                        },
                        captureFrame: function(frameOpts) {
                            return rpcCall('webAgentCaptureFrame', [sId, JSON.stringify(frameOpts || {})]);
                        },
                        startStream: function(streamOpts, onFrame) {
                            return rpcCall('webAgentStartStream', [sId, JSON.stringify(streamOpts || {})], onFrame);
                        },
                        stopStream: function() {
                            return rpcCall('webAgentStopStream', [sId]);
                        },
                        run: function(runConfig, onEvent) {
                            return rpcCall('webAgentRunGoal', [sId, JSON.stringify(runConfig || {})], onEvent);
                        },
                        pause: function() {
                            return rpcCall('webAgentPause', [sId]);
                        },
                        resume: function() {
                            return rpcCall('webAgentResume', [sId]);
                        },
                        stop: function() {
                            return rpcCall('webAgentStopRun', [sId]);
                        },
                        touch: function(normX, normY) {
                            return rpcCall('webAgentTouch', [sId, Number(normX), Number(normY)]);
                        },
                        scroll: function(normDx, normDy) {
                            return rpcCall('webAgentScroll', [sId, Number(normDx || 0), Number(normDy || 0)]);
                        },
                        typeText: function(text, submit) {
                            return rpcCall('webAgentTypeText', [sId, String(text || ''), !!submit]);
                        },
                        pressKey: function(key) {
                            return rpcCall('webAgentPressKey', [sId, String(key || '')]);
                        },
                        openInTab: function() {
                            return rpcCall('webAgentOpenInTab', [sId]);
                        },
                        close: function() {
                            return rpcCall('webAgentCloseSession', [sId]);
                        }
                    };
                });
            },
            listSessions: function() {
                return rpcCall('webAgentListSessions', []);
            },
            closeAll: function() {
                return rpcCall('webAgentCloseAll', []);
            }
        }
    };
    console.log("⚡ [Omni Studio Lab] window.Omni SDK initialized & ready.");
})();
""".trimIndent()
val DEFAULT_PYTHON_LAB_HTML = """
<!-- omni-python-lab-v4 -->
<!DOCTYPE html></find>
<html lang="en">
<head>
    <meta charset="UTF-8">
    <meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no">
    <title>Python Lab</title>
    <style>
        *, *::before, *::after { box-sizing: border-box; }
        html, body { margin: 0; padding: 0; height: 100%; background-color: #0D1117; color: #E8EAED; font-family: ui-sans-serif, system-ui, -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif; -webkit-tap-highlight-color: transparent; }
        button, input, textarea { font: inherit; color: inherit; background: transparent; border: 0; margin: 0; padding: 0; }
        button { cursor: pointer; }
        pre { margin: 0; }
        .mono, .font-mono { font-family: ui-monospace, SFMono-Regular, Menlo, Monaco, Consolas, "Liberation Mono", "Courier New", monospace; }
        .hidden { display: none !important; }
        .block { display: block; }
        .inline-block { display: inline-block; }
        .flex { display: flex; }
        .grid { display: grid; }
        .grid-cols-2 { grid-template-columns: repeat(2, minmax(0, 1fr)); }
        .flex-col { flex-direction: column; }
        .flex-1 { flex: 1 1 0%; min-height: 0; }
        .shrink-0 { flex-shrink: 0; }
        .items-center { align-items: center; }
        .justify-center { justify-content: center; }
        .justify-between { justify-content: space-between; }
        .relative { position: relative; }
        .fixed { position: fixed; }
        .absolute { position: absolute; }
        .inset-0 { inset: 0; }
        .top-0 { top: 0; }
        .left-0 { left: 0; }
        .bottom-0 { bottom: 0; }
        .top-1 { top: 0.25rem; }
        .right-1 { right: 0.25rem; }
        .z-40 { z-index: 40; }
        .z-50 { z-index: 50; }
        .h-screen { height: 100vh; height: 100dvh; }
        .h-full { height: 100%; }
        .h-11 { height: 2.75rem; }
        .h-8 { height: 2rem; }
        .h-7 { height: 1.75rem; }
        .h-2 { height: 0.5rem; }
        .h-1\.5 { height: 0.375rem; }
        .w-full { width: 100%; }
        .w-72 { width: 18rem; }
        .max-w-\[85vw\] { max-width: 85vw; }
        .w-10 { width: 2.5rem; }
        .w-8 { width: 2rem; }
        .w-7 { width: 1.75rem; }
        .w-2 { width: 0.5rem; }
        .w-1\.5 { width: 0.375rem; }
        .min-w-0 { min-width: 0; }
        .overflow-hidden { overflow: hidden; }
        .overflow-y-auto { overflow-y: auto; }
        .p-2 { padding: 0.5rem; }
        .p-2\.5 { padding: 0.625rem; }
        .p-3 { padding: 0.75rem; }
        .px-1 { padding-left: 0.25rem; padding-right: 0.25rem; }
        .px-2 { padding-left: 0.5rem; padding-right: 0.5rem; }
        .px-2\.5 { padding-left: 0.625rem; padding-right: 0.625rem; }
        .px-3 { padding-left: 0.75rem; padding-right: 0.75rem; }
        .px-3\.5 { padding-left: 0.875rem; padding-right: 0.875rem; }
        .py-0\.5 { padding-top: 0.125rem; padding-bottom: 0.125rem; }
        .py-1 { padding-top: 0.25rem; padding-bottom: 0.25rem; }
        .py-1\.5 { padding-top: 0.375rem; padding-bottom: 0.375rem; }
        .py-2 { padding-top: 0.5rem; padding-bottom: 0.5rem; }
        .pt-3 { padding-top: 0.75rem; }
        .pb-2 { padding-bottom: 0.5rem; }
        .pb-3 { padding-bottom: 0.75rem; }
        .pr-2 { padding-right: 0.5rem; }
        .ml-0\.5 { margin-left: 0.125rem; }
        .gap-1 { gap: 0.25rem; }
        .gap-1\.5 { gap: 0.375rem; }
        .gap-2 { gap: 0.5rem; }
        .gap-3 { gap: 0.75rem; }
        .space-y-1 > * + * { margin-top: 0.25rem; }
        .space-y-1\.5 > * + * { margin-top: 0.375rem; }
        .space-y-2 > * + * { margin-top: 0.5rem; }
        .space-y-3 > * + * { margin-top: 0.75rem; }
        .space-y-4 > * + * { margin-top: 1rem; }
        .text-\[10px\] { font-size: 10px; line-height: 14px; }
        .text-\[11px\] { font-size: 11px; line-height: 15px; }
        .text-xs { font-size: 0.75rem; line-height: 1rem; }
        .text-sm { font-size: 0.875rem; line-height: 1.25rem; }
        .text-base { font-size: 1rem; line-height: 1.5rem; }
        .font-bold { font-weight: 700; }
        .font-semibold { font-weight: 600; }
        .leading-none { line-height: 1; }
        .leading-5 { line-height: 1.25rem; }
        .tracking-wide { letter-spacing: 0.025em; }
        .tracking-wider { letter-spacing: 0.05em; }
        .uppercase { text-transform: uppercase; }
        .text-left { text-align: left; }
        .text-right { text-align: right; }
        .truncate { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
        .whitespace-pre-wrap { white-space: pre-wrap; }
        .select-none { user-select: none; -webkit-user-select: none; }
        .select-text { user-select: text; -webkit-user-select: text; }
        .resize-none { resize: none; }
        .outline-none { outline: none; }
        .cursor-pointer { cursor: pointer; }
        .border { border: 1px solid #30363D; }
        .border-r { border-right: 1px solid #30363D; }
        .border-b { border-bottom: 1px solid #30363D; }
        .border-t { border-top: 1px solid #30363D; }
        .border-t-2 { border-top: 2px solid #00E5FF; }
        .rounded { border-radius: 0.25rem; }
        .rounded-md { border-radius: 0.375rem; }
        .rounded-lg { border-radius: 0.5rem; }
        .rounded-full { border-radius: 9999px; }
        .shadow-lg { box-shadow: 0 10px 15px -3px rgba(0,0,0,0.45); }
        .bg-black { background-color: #000000; }
        .bg-black\/60 { background-color: rgba(0,0,0,0.6); }
        .bg-transparent { background-color: transparent; }
        .bg-\[\#0D1117\] { background-color: #0D1117; }
        .bg-\[\#161B22\] { background-color: #161B22; }
        .bg-\[\#1F242C\] { background-color: #1F242C; }
        .bg-\[\#21262D\] { background-color: #21262D; }
        .bg-\[\#21262D\]\/70 { background-color: rgba(33,38,45,0.7); }
        .bg-\[\#00E5FF\] { background-color: #00E5FF; }
        .bg-\[\#00E5FF\]\/15 { background-color: rgba(0,229,255,0.15); }
        .bg-\[\#3FB950\]\/15 { background-color: rgba(63,185,80,0.15); }
        .bg-\[\#1F6FEB\] { background-color: #1F6FEB; }
        .bg-\[\#1F6FEB\]\/20 { background-color: rgba(31,111,235,0.2); }
        .bg-\[\#E5A93C\]\/20 { background-color: rgba(229,169,60,0.2); }
        .bg-\[\#238636\] { background-color: #238636; }
        .bg-\[\#238636\]\/20 { background-color: rgba(35,134,54,0.2); }
        .bg-\[\#DA3633\] { background-color: #DA3633; }
        .bg-\[\#DA3633\]\/20 { background-color: rgba(218,54,51,0.2); }
        .bg-\[\#F85149\] { background-color: #F85149; }
        .text-white { color: #FFFFFF; }
        .text-\[\#0D1117\] { color: #0D1117; }
        .text-\[\#00E5FF\] { color: #00E5FF; }
        .text-\[\#8AB4F8\] { color: #8AB4F8; }
        .text-\[\#58A6FF\] { color: #58A6FF; }
        .text-\[\#3FB950\] { color: #3FB950; }
        .text-\[\#81C784\] { color: #81C784; }
        .text-\[\#E5A93C\] { color: #E5A93C; }
        .text-\[\#F85149\] { color: #F85149; }
        .text-\[\#E8EAED\] { color: #E8EAED; }
        .text-\[\#C9D1D9\] { color: #C9D1D9; }
        .text-\[\#8B949E\] { color: #8B949E; }
        .text-\[\#484F58\] { color: #484F58; }
        .border-\[\#21262D\] { border-color: #21262D; }
        .border-\[\#30363D\] { border-color: #30363D; }
        .border-\[\#00E5FF\] { border-color: #00E5FF; }
        .border-\[\#3FB950\] { border-color: #3FB950; }
        .border-\[\#3FB950\]\/40 { border-color: rgba(63,185,80,0.4); }
        .border-\[\#58A6FF\]\/40 { border-color: rgba(88,166,255,0.4); }
        .border-\[\#E5A93C\]\/40 { border-color: rgba(229,169,60,0.4); }
        .border-\[\#F85149\]\/40 { border-color: rgba(248,81,73,0.4); }
        .hover\:bg-\[\#21262D\]:hover { background-color: #21262D; }
        .hover\:bg-\[\#30363D\]:hover { background-color: #30363D; }
        .hover\:bg-\[\#33EAFF\]:hover { background-color: #33EAFF; }
        .hover\:bg-\[\#FF7B72\]:hover { background-color: #FF7B72; }
        .hover\:bg-\[\#388BFD\]:hover { background-color: #388BFD; }
        .hover\:bg-\[\#2EA043\]:hover { background-color: #2EA043; }
        .hover\:bg-\[\#DA3633\]\/30:hover { background-color: rgba(218,54,51,0.3); }
        .hover\:text-white:hover { color: #FFFFFF; }
        .hover\:text-\[\#00E5FF\]:hover { color: #00E5FF; }
        .hover\:border-\[\#00E5FF\]:hover { border-color: #00E5FF; }
        .focus\:border-\[\#00E5FF\]:focus { border-color: #00E5FF; }
        .transform { transform: translateX(0); }
        .-translate-x-full { transform: translateX(-100%); }
        .transition { transition: all 150ms ease; }
        .transition-transform { transition: transform 200ms ease; }
        .duration-200 { transition-duration: 200ms; }
        .active\:scale-95:active { transform: scale(0.95); }
        @keyframes pulse { 0%, 100% { opacity: 1; } 50% { opacity: 0.45; } }
        .animate-pulse { animation: pulse 1.6s cubic-bezier(0.4,0,0.6,1) infinite; }
        ::-webkit-scrollbar { width: 6px; height: 6px; }
        ::-webkit-scrollbar-thumb { background: #30363D; border-radius: 3px; }
    </style>
</head>
<body class="flex flex-col h-screen overflow-hidden text-sm">
    <!-- Slim Single-Row Header -->
    <header class="flex items-center justify-between px-2.5 h-11 bg-[#161B22] border-b border-[#30363D] shrink-0">
        <div class="flex items-center gap-2 min-w-0">
            <button id="btn-sidebar-toggle" title="Open Sidebar" class="relative flex items-center justify-center w-8 h-8 rounded-lg bg-[#21262D] border border-[#30363D] text-[#E8EAED] active:scale-95 transition">
                <span class="text-base leading-none">☰</span>
                <span id="sidebar-unread-dot" class="hidden absolute top-1 right-1 w-2 h-2 rounded-full bg-[#00E5FF]"></span>
            </button>
            <span class="text-base">🐍</span>
            <span id="active-view-label" class="font-bold text-xs text-[#00E5FF] truncate">Editor</span>
            <span id="status-pill" class="px-2 py-0.5 text-[10px] font-bold rounded-full bg-[#21262D] text-[#8B949E] border border-[#30363D] shrink-0">Idle</span>
        </div>
        <div class="flex items-center gap-1.5 shrink-0">
            <button id="btn-top-paste" title="Paste Code" class="px-2.5 py-1 text-[11px] font-bold rounded-lg bg-[#21262D] text-[#8AB4F8] border border-[#30363D] active:scale-95 transition">Paste</button>
            <button id="btn-top-copy" title="Copy Code" class="px-2.5 py-1 text-[11px] font-bold rounded-lg bg-[#21262D] text-[#8AB4F8] border border-[#30363D] active:scale-95 transition">Copy</button>
            <button id="btn-quick-console" title="Toggle Console" class="relative px-2 py-1 text-[11px] font-semibold rounded-lg bg-[#21262D] text-[#C9D1D9] border border-[#30363D] active:scale-95 transition">
                <span>📺</span>
                <span id="unread-dot" class="hidden inline-block w-1.5 h-1.5 rounded-full bg-[#00E5FF] ml-0.5"></span>
            </button>
            <button id="btn-run" class="flex items-center gap-1 px-3 py-1 font-bold text-xs rounded-lg bg-[#00E5FF] text-[#0D1117] hover:bg-[#33EAFF] active:scale-95 transition">
                <span>▶</span> <span>Run</span>
            </button>
            <button id="btn-stop" class="hidden px-2.5 py-1 font-bold text-xs rounded-lg bg-[#F85149] text-white hover:bg-[#FF7B72] active:scale-95 transition">
                ■ Stop
            </button>
        </div>
    </header>

    <!-- Slide-Out Sidebar Backdrop -->
    <div id="sidebar-backdrop" class="hidden fixed inset-0 bg-black/60 z-40"></div>

    <!-- Organized Slide-Out Sidebar Drawer -->
    <aside id="sidebar-drawer" class="fixed top-0 left-0 bottom-0 w-72 max-w-[85vw] bg-[#161B22] border-r border-[#30363D] z-50 transform -translate-x-full transition-transform duration-200 flex flex-col">
        <div class="flex items-center justify-between px-3.5 h-11 border-b border-[#30363D] shrink-0">
            <div class="flex items-center gap-2">
                <span class="text-base">🐍</span>
                <span class="font-bold text-xs text-[#00E5FF] tracking-wide">Python Lab</span>
            </div>
            <button id="btn-sidebar-close" class="w-7 h-7 flex items-center justify-center rounded-md bg-[#21262D] text-[#8B949E] hover:text-white text-xs font-bold">✕</button>
        </div>

        <div class="flex-1 overflow-y-auto p-3 space-y-4">
            <!-- Section 1: Workspace Views -->
            <div class="space-y-1.5">
                <div class="px-1 text-[10px] font-bold uppercase tracking-wider text-[#8B949E]">Workspace</div>
                <div class="space-y-1">
                    <button data-tab="editor" class="tab-btn w-full flex items-center justify-between px-2.5 py-2 rounded-lg text-xs font-bold bg-[#1F242C] text-[#00E5FF] border border-[#30363D]">
                        <span>💻 Code Editor</span>
                    </button>
                    <button data-tab="console" class="tab-btn w-full flex items-center justify-between px-2.5 py-2 rounded-lg text-xs font-semibold text-[#C9D1D9] hover:bg-[#21262D]">
                        <span>📺 Console Output</span>
                        <span id="sidebar-console-dot" class="hidden w-2 h-2 rounded-full bg-[#00E5FF]"></span>
                    </button>
                    <button data-tab="repl" class="tab-btn w-full flex items-center justify-between px-2.5 py-2 rounded-lg text-xs font-semibold text-[#C9D1D9] hover:bg-[#21262D]">
                        <span>⚡ Interactive REPL</span>
                    </button>
                    <button data-tab="library" class="tab-btn w-full flex items-center justify-between px-2.5 py-2 rounded-lg text-xs font-semibold text-[#C9D1D9] hover:bg-[#21262D]">
                        <span>📚 Scripts Library</span>
                    </button>
                </div>
            </div>

            <!-- Section 2: Editor Actions -->
            <div class="space-y-1.5 border-t border-[#21262D] pt-3">
                <div class="px-1 text-[10px] font-bold uppercase tracking-wider text-[#8B949E]">Editor Actions</div>
                <div class="grid grid-cols-2 gap-1.5">
                    <button id="btn-paste" class="px-2.5 py-2 rounded-lg bg-[#21262D] text-[#8AB4F8] text-xs font-semibold text-left hover:bg-[#30363D]">📋 Paste</button>
                    <button id="btn-copy-code" class="px-2.5 py-2 rounded-lg bg-[#21262D] text-[#8AB4F8] text-xs font-semibold text-left hover:bg-[#30363D]">📄 Copy</button>
                    <button id="btn-save-lib" class="px-2.5 py-2 rounded-lg bg-[#21262D] text-[#3FB950] text-xs font-semibold text-left hover:bg-[#30363D]">💾 Save</button>
                    <button id="btn-clear-code" class="px-2.5 py-2 rounded-lg bg-[#21262D] text-[#F85149] text-xs font-semibold text-left hover:bg-[#30363D]">🗑️ Clear</button>
                </div>
            </div>

            <!-- Section 3: Snippets -->
            <div class="space-y-1.5 border-t border-[#21262D] pt-3">
                <div class="px-1 text-[10px] font-bold uppercase tracking-wider text-[#8B949E]">Quick Snippets</div>
                <div class="space-y-1">
                    <button data-snippet="hello" class="snippet-btn w-full px-2.5 py-1.5 rounded-lg bg-[#21262D]/70 text-[#C9D1D9] text-xs text-left hover:bg-[#30363D] hover:text-[#00E5FF]">👋 Interactive Stdin Demo</button>
                    <button data-snippet="storage" class="snippet-btn w-full px-2.5 py-1.5 rounded-lg bg-[#21262D]/70 text-[#C9D1D9] text-xs text-left hover:bg-[#30363D] hover:text-[#00E5FF]">📂 Storage & Filesystem Walk</button>
                    <button data-snippet="diag" class="snippet-btn w-full px-2.5 py-1.5 rounded-lg bg-[#21262D]/70 text-[#C9D1D9] text-xs text-left hover:bg-[#30363D] hover:text-[#00E5FF]">🔍 Device & Kernel Diagnostics</button>
                    <button data-snippet="bench" class="snippet-btn w-full px-2.5 py-1.5 rounded-lg bg-[#21262D]/70 text-[#C9D1D9] text-xs text-left hover:bg-[#30363D] hover:text-[#00E5FF]">⏱️ Prime Sieve Benchmark</button>
                    <button data-snippet="http" class="snippet-btn w-full px-2.5 py-1.5 rounded-lg bg-[#21262D]/70 text-[#C9D1D9] text-xs text-left hover:bg-[#30363D] hover:text-[#00E5FF]">🌐 Network & Public IP Fetcher</button>
                </div>
            </div>

            <!-- Section 4: Runtime & Power Settings -->
            <div class="space-y-1.5 border-t border-[#21262D] pt-3">
                <div class="px-1 text-[10px] font-bold uppercase tracking-wider text-[#8B949E]">Settings & Power</div>
                <div class="space-y-1.5">
                    <button id="toggle-wakelock-btn" class="w-full flex items-center justify-between px-2.5 py-2 rounded-lg bg-[#21262D] border border-[#30363D] text-xs font-semibold text-white">
                        <span>⚡ Background WakeLock</span>
                        <span id="wakelock-badge" class="text-[10px] font-bold text-[#8B949E]">OFF</span>
                    </button>
                    <button id="toggle-awake-btn" class="w-full flex items-center justify-between px-2.5 py-2 rounded-lg bg-[#21262D] border border-[#30363D] text-xs font-semibold text-white">
                        <span>📱 Keep Screen Awake</span>
                        <span id="awake-badge" class="text-[10px] font-bold text-[#8B949E]">OFF</span>
                    </button>
                    <button id="btn-flush-runtime" class="w-full px-2.5 py-2 rounded-lg bg-[#DA3633]/20 border border-[#F85149]/40 text-[#F85149] text-xs font-bold text-left hover:bg-[#DA3633]/30">🧹 Flush & Reset Runtime</button>
                </div>
            </div>
        </div>
    </aside>

    <!-- Main Screen Container -->
    <main class="flex-1 relative overflow-hidden bg-[#0D1117]">
        <!-- TAB 1: Code Editor -->
        <section id="tab-editor" class="tab-content flex flex-col h-full">
            <div class="flex-1 flex overflow-hidden relative">
                <div id="line-numbers" class="w-10 pt-3 pb-3 pr-2 text-right text-[11px] font-mono text-[#484F58] select-none bg-[#0D1117] border-r border-[#21262D] overflow-hidden">1</div>
                <textarea id="code-input" spellcheck="false" class="flex-1 h-full p-3 bg-transparent text-[#E8EAED] font-mono text-xs outline-none resize-none leading-5" placeholder="# Write or paste Python code here...&#10;print('Hello from Nexus!')"></textarea>
            </div>
        </section>

        <!-- TAB 2: Live Console / Output & Stdin -->
        <section id="tab-console" class="tab-content hidden flex flex-col h-full bg-black">
            <div class="flex items-center justify-between px-3 py-1.5 bg-[#161B22] border-b border-[#21262D] text-xs shrink-0">
                <div class="flex items-center gap-2">
                    <span class="font-bold text-[#81C784]">📺 STDOUT / STDERR</span>
                    <span id="output-meta" class="text-[10px] text-[#8B949E]">0 chars</span>
                </div>
                <div class="flex items-center gap-2">
                    <button id="btn-copy-output" class="px-2 py-0.5 rounded bg-[#21262D] text-[#8AB4F8] hover:bg-[#30363D]">📋 Copy</button>
                    <button id="btn-clear-output" class="px-2 py-0.5 rounded bg-[#21262D] text-[#F85149] hover:bg-[#30363D]">🗑️ Clear</button>
                </div>
            </div>

            <pre id="console-output" class="flex-1 p-3 text-xs font-mono text-[#81C784] overflow-y-auto whitespace-pre-wrap select-text leading-5">Python Lab Ready. Tap [▶ Run] to execute code on Nexus.</pre>

            <div id="stdin-bar" class="hidden flex items-center gap-2 p-2.5 bg-[#161B22] border-t-2 border-[#00E5FF] shadow-lg shrink-0">
                <span class="text-xs font-bold text-[#00E5FF] shrink-0 flex items-center gap-1">
                    <span class="animate-pulse">💬</span> <span id="stdin-prompt">INPUT ></span>
                </span>
                <input id="stdin-input" type="text" autocomplete="off" class="flex-1 px-3 py-1.5 bg-[#0D1117] border border-[#30363D] focus:border-[#00E5FF] rounded text-xs font-mono text-white outline-none" placeholder="Type input and press Enter...">
                <button id="btn-stdin-submit" class="px-3 py-1.5 bg-[#00E5FF] text-[#0D1117] font-bold rounded text-xs hover:bg-[#33EAFF] active:scale-95 transition">Send ⏎</button>
            </div>
        </section>

        <!-- TAB 3: Interactive REPL -->
        <section id="tab-repl" class="tab-content hidden flex flex-col h-full bg-black">
            <div class="flex items-center justify-between px-3 py-1.5 bg-[#161B22] border-b border-[#21262D] text-xs shrink-0">
                <span class="font-bold text-[#00E5FF]">⚡ Interactive Line REPL</span>
                <button id="btn-clear-repl" class="px-2 py-0.5 rounded bg-[#21262D] text-[#8B949E] hover:text-white">Clear</button>
            </div>
            <pre id="repl-history" class="flex-1 p-3 text-xs font-mono text-[#C9D1D9] overflow-y-auto whitespace-pre-wrap select-text leading-5">Python 3.11 interactive REPL ready.&#10;>>> </pre>
            <div class="flex items-center gap-2 p-2 bg-[#161B22] border-t border-[#30363D] shrink-0">
                <span class="font-mono text-xs font-bold text-[#00E5FF]">>>></span>
                <input id="repl-input" type="text" class="flex-1 px-3 py-1.5 bg-[#0D1117] border border-[#30363D] focus:border-[#00E5FF] rounded text-xs font-mono text-white outline-none" placeholder="e.g. 2 + 2 or os.listdir('.')">
                <button id="btn-repl-send" class="px-3 py-1.5 bg-[#1F6FEB] text-white font-bold rounded text-xs hover:bg-[#388BFD]">Run</button>
            </div>
        </section>

        <!-- TAB 4: Scripts Library -->
        <section id="tab-library" class="tab-content hidden flex flex-col h-full p-3 overflow-y-auto space-y-3">
            <div class="flex items-center justify-between border-b border-[#30363D] pb-2">
                <div>
                    <h2 class="font-bold text-white text-sm">📚 Saved Scripts & Templates</h2>
                    <p class="text-[11px] text-[#8B949E]">Tap Load to open any script in the editor</p>
                </div>
                <button id="btn-new-script" class="px-2.5 py-1 rounded bg-[#238636] text-white font-bold text-xs hover:bg-[#2EA043]">+ New</button>
            </div>
            <div id="library-list" class="space-y-2"></div>
        </section>
    </main>

    <script>
        (function() {
            var activeTab = 'editor';
            var isRunning = false;
            var isWakeLockOn = false;
            var isKeepAwakeOn = false;
            var currentProvideInput = null;

            var codeInput = document.getElementById('code-input');
            var lineNumbers = document.getElementById('line-numbers');
            var consoleOutput = document.getElementById('console-output');
            var outputMeta = document.getElementById('output-meta');
            var statusPill = document.getElementById('status-pill');
            var activeViewLabel = document.getElementById('active-view-label');
            var unreadDot = document.getElementById('unread-dot');
            var sidebarUnreadDot = document.getElementById('sidebar-unread-dot');
            var sidebarConsoleDot = document.getElementById('sidebar-console-dot');
            var btnRun = document.getElementById('btn-run');
            var btnStop = document.getElementById('btn-stop');
            var stdinBar = document.getElementById('stdin-bar');
            var stdinPrompt = document.getElementById('stdin-prompt');
            var stdinInput = document.getElementById('stdin-input');
            var btnStdinSubmit = document.getElementById('btn-stdin-submit');
            var sidebarDrawer = document.getElementById('sidebar-drawer');
            var sidebarBackdrop = document.getElementById('sidebar-backdrop');

            var VIEW_TITLES = {
                editor: 'Editor',
                console: 'Console',
                repl: 'REPL',
                library: 'Library'
            };

            function openSidebar() {
                sidebarBackdrop.classList.remove('hidden');
                sidebarDrawer.classList.remove('-translate-x-full');
            }

            function closeSidebar() {
                sidebarDrawer.classList.add('-translate-x-full');
                sidebarBackdrop.classList.add('hidden');
            }

            document.getElementById('btn-sidebar-toggle').addEventListener('click', openSidebar);
            document.getElementById('btn-sidebar-close').addEventListener('click', closeSidebar);
            sidebarBackdrop.addEventListener('click', closeSidebar);

            var STARTER_TEMPLATES = [
                {
                    id: 'tmpl_hello',
                    title: '👋 Interactive Stdin Demo',
                    code: '# Python Lab Interactive Demo\nname = input("Enter your name: ")\nprint("Welcome to Nexus, " + name + "!")\nage = input("Enter your age: ")\nprint("In 5 years, you will be " + str(int(age) + 5) + " years old.")'
                },
                {
                    id: 'tmpl_storage',
                    title: '📂 Storage & Filesystem Walk',
                    code: 'import os\n\npath = "/storage/emulated/0"\nprint("Scanning: " + path)\nitems = os.listdir(path)\nprint("Found " + str(len(items)) + " items:\\n")\nfor item in sorted(items)[:20]:\n    full = os.path.join(path, item)\n    is_dir = os.path.isdir(full)\n    size = os.path.getsize(full) if not is_dir else 0\n    print(("📁 " if is_dir else "📄 ") + item + (" (" + str(size // 1024) + " KB)" if not is_dir else ""))'
                },
                {
                    id: 'tmpl_diag',
                    title: '🔍 Device & Kernel Diagnostics',
                    code: 'import sys, platform, os\n\nprint("Python Version : " + platform.python_version())\nprint("Platform OS    : " + sys.platform)\nprint("Architecture   : " + str(platform.architecture()))\nprint("CPU Cores      : " + str(os.cpu_count()))\nprint("Working Dir    : " + os.getcwd())'
                },
                {
                    id: 'tmpl_bench',
                    title: '⏱️ Prime Sieve Benchmark',
                    code: 'import time\n\ndef sieve(n):\n    primes = [True] * (n + 1)\n    p = 2\n    while p * p <= n:\n        if primes[p]:\n            for i in range(p * p, n + 1, p):\n                primes[i] = False\n        p += 1\n    return [p for p in range(2, n + 1) if primes[p]]\n\nt0 = time.time()\nfound = sieve(100000)\nelapsed = (time.time() - t0) * 1000\nprint("Computed " + str(len(found)) + " primes in " + "{:.2f}".format(elapsed) + " ms.")\nprint("Highest prime: " + str(found[-1]))'
                },
                {
                    id: 'tmpl_http',
                    title: '🌐 Network & Public IP Fetcher',
                    code: 'import urllib.request, json\n\nprint("Pinging external API...")\nreq = urllib.request.urlopen("https://api.ipify.org?format=json", timeout=10)\nres = json.loads(req.read().decode("utf-8"))\nprint("Connected! Public IP: " + res.get("ip", "unknown"))'
                }
            ];

            document.querySelectorAll('.tab-btn').forEach(function(btn) {
                btn.addEventListener('click', function() {
                    switchTab(btn.getAttribute('data-tab'));
                    closeSidebar();
                });
            });

            document.getElementById('btn-quick-console').addEventListener('click', function() {
                switchTab(activeTab === 'console' ? 'editor' : 'console');
            });

            function switchTab(tabId) {
                activeTab = tabId;
                activeViewLabel.innerText = VIEW_TITLES[tabId] || 'Python Lab';
                document.querySelectorAll('.tab-btn').forEach(function(b) {
                    var isCur = b.getAttribute('data-tab') === tabId;
                    b.className = 'tab-btn w-full flex items-center justify-between px-2.5 py-2 rounded-lg text-xs ' +
                        (isCur ? 'font-bold bg-[#1F242C] text-[#00E5FF] border border-[#30363D]' : 'font-semibold text-[#C9D1D9] hover:bg-[#21262D]');
                });
                document.querySelectorAll('.tab-content').forEach(function(c) {
                    c.classList.add('hidden');
                });
                var target = document.getElementById('tab-' + tabId);
                if (target) target.classList.remove('hidden');
                if (tabId === 'console') {
                    unreadDot.classList.add('hidden');
                    sidebarUnreadDot.classList.add('hidden');
                    sidebarConsoleDot.classList.add('hidden');
                }
            }

            function updateLineNumbers() {
                var lines = codeInput.value.split('\n').length;
                var arr = [];
                for (var i = 1; i <= lines; i++) arr.push(i);
                lineNumbers.innerText = arr.join('\n');
            }

            codeInput.addEventListener('input', updateLineNumbers);
            codeInput.addEventListener('scroll', function() {
                lineNumbers.scrollTop = codeInput.scrollTop;
            });
            codeInput.addEventListener('keydown', function(e) {
                if (e.key === 'Tab') {
                    e.preventDefault();
                    var start = this.selectionStart;
                    var end = this.selectionEnd;
                    this.value = this.value.substring(0, start) + '    ' + this.value.substring(end);
                    this.selectionStart = this.selectionEnd = start + 4;
                    updateLineNumbers();
                }
            });

            var savedCode = localStorage.getItem('nexus_py_code');
            codeInput.value = savedCode !== null ? savedCode : STARTER_TEMPLATES[0].code;
            updateLineNumbers();

            btnRun.addEventListener('click', function() {
                executeCode(codeInput.value);
            });

            function executeCode(code) {
                if (isRunning) return;
                var trimmed = code.trim();
                if (!trimmed) {
                    if (window.Omni) window.Omni.toast('Write some Python code first');
                    return;
                }
                localStorage.setItem('nexus_py_code', code);

                isRunning = true;
                btnRun.classList.add('hidden');
                btnStop.classList.remove('hidden');
                statusPill.innerText = 'Running';
                statusPill.className = 'px-2 py-0.5 text-[10px] font-bold rounded-full bg-[#1F6FEB]/20 text-[#58A6FF] border border-[#58A6FF]/40 shrink-0';
                consoleOutput.innerText = '';
                outputMeta.innerText = '0 chars';
                stdinBar.classList.add('hidden');
                if (window.Omni) window.Omni.vibrate(25);

                switchTab('console');

                var totalChars = 0;

                window.Omni.python.run(
                    code,
                    function(chunk) {
                        consoleOutput.innerText += chunk;
                        totalChars += chunk.length;
                        outputMeta.innerText = totalChars + ' chars';
                        consoleOutput.scrollTop = consoleOutput.scrollHeight;
                        if (activeTab !== 'console') {
                            unreadDot.classList.remove('hidden');
                            sidebarUnreadDot.classList.remove('hidden');
                            sidebarConsoleDot.classList.remove('hidden');
                        }
                    },
                    function(prompt, provide) {
                        currentProvideInput = provide;
                        statusPill.innerText = 'Input';
                        statusPill.className = 'px-2 py-0.5 text-[10px] font-bold rounded-full bg-[#E5A93C]/20 text-[#E5A93C] border border-[#E5A93C]/40 shrink-0';
                        stdinPrompt.innerText = (prompt || 'INPUT').trim() + ' >';
                        stdinInput.value = '';
                        stdinBar.classList.remove('hidden');
                        switchTab('console');
                        setTimeout(function() { stdinInput.focus(); }, 150);
                        if (window.Omni) {
                            window.Omni.vibrate(40);
                            window.Omni.toast('Python awaiting input');
                        }
                    }
                ).then(function(finalOutput) {
                    finishRun(true, finalOutput);
                }).catch(function(err) {
                    finishRun(false, err ? err.message : 'Execution error');
                });
            }

            function finishRun(success, result) {
                isRunning = false;
                btnRun.classList.remove('hidden');
                btnStop.classList.add('hidden');
                stdinBar.classList.add('hidden');
                currentProvideInput = null;

                if (success) {
                    statusPill.innerText = 'Ready';
                    statusPill.className = 'px-2 py-0.5 text-[10px] font-bold rounded-full bg-[#238636]/20 text-[#3FB950] border border-[#3FB950]/40 shrink-0';
                    if (result && !consoleOutput.innerText.includes(result)) {
                        consoleOutput.innerText += '\n' + result;
                    }
                    if (window.Omni) window.Omni.toast('Execution finished');
                } else {
                    statusPill.innerText = 'Error';
                    statusPill.className = 'px-2 py-0.5 text-[10px] font-bold rounded-full bg-[#DA3633]/20 text-[#F85149] border border-[#F85149]/40 shrink-0';
                    consoleOutput.innerText += '\n❌ ' + result;
                    if (window.Omni) window.Omni.toast('Script error');
                }
                outputMeta.innerText = consoleOutput.innerText.length + ' chars';
                consoleOutput.scrollTop = consoleOutput.scrollHeight;
            }

            function submitStdin() {
                if (!currentProvideInput) return;
                var val = stdinInput.value;
                consoleOutput.innerText += (stdinPrompt.innerText + ' ' + val + '\n');
                var fn = currentProvideInput;
                currentProvideInput = null;
                stdinBar.classList.add('hidden');
                statusPill.innerText = 'Running';
                statusPill.className = 'px-2 py-0.5 text-[10px] font-bold rounded-full bg-[#1F6FEB]/20 text-[#58A6FF] border border-[#58A6FF]/40 shrink-0';
                fn(val);
            }

            btnStdinSubmit.addEventListener('click', submitStdin);
            stdinInput.addEventListener('keydown', function(e) {
                if (e.key === 'Enter') {
                    e.preventDefault();
                    submitStdin();
                }
            });

            btnStop.addEventListener('click', function() {
                if (window.Omni) {
                    window.Omni.python.run('import sys; sys.exit(0)', function(){}, function(){});
                    window.Omni.toast('Interrupted script');
                }
                finishRun(false, 'Halted by user');
            });

            document.querySelectorAll('.snippet-btn').forEach(function(b) {
                b.addEventListener('click', function() {
                    var sType = b.getAttribute('data-snippet');
                    var match = STARTER_TEMPLATES.find(function(t) { return t.id.indexOf(sType) !== -1; });
                    if (match) {
                        codeInput.value = match.code;
                        updateLineNumbers();
                        switchTab('editor');
                        closeSidebar();
                        if (window.Omni) window.Omni.toast('Loaded ' + match.title);
                    }
                });
            });

            function pyToast(msg) {
                try {
                    if (window.Omni && window.Omni.toast) { window.Omni.toast(msg); return; }
                    if (window.__OmniStudioLabBridge && window.__OmniStudioLabBridge.toast) { window.__OmniStudioLabBridge.toast(String(msg)); return; }
                } catch(_) {}
            }
            function pyReadClipboard() {
                try {
                    if (window.Omni && window.Omni.getClipboard) return window.Omni.getClipboard() || '';
                    if (window.__OmniStudioLabBridge && window.__OmniStudioLabBridge.getClipboardText) return window.__OmniStudioLabBridge.getClipboardText() || '';
                    if (window.OmniClipboardBridge && window.OmniClipboardBridge.getClipboardText) return window.OmniClipboardBridge.getClipboardText() || '';
                } catch(_) {}
                return '';
            }
            function pyCopyText(txt) {
                try {
                    if (window.Omni && window.Omni.copy) { window.Omni.copy(txt); return true; }
                    if (window.__OmniStudioLabBridge && window.__OmniStudioLabBridge.copyToClipboard) { window.__OmniStudioLabBridge.copyToClipboard(String(txt)); return true; }
                    if (window.OmniClipboardBridge && window.OmniClipboardBridge.setClipboardText) { window.OmniClipboardBridge.setClipboardText(String(txt)); return true; }
                } catch(_) {}
                return false;
            }
            function handlePasteToEditor() {
                var clip = pyReadClipboard();
                if (clip) {
                    codeInput.value = clip;
                    localStorage.setItem('nexus_py_code', clip);
                    updateLineNumbers();
                    switchTab('editor');
                    pyToast('Pasted from clipboard');
                } else {
                    pyToast('Clipboard is empty');
                }
            }
            function handleCopyFromEditor() {
                if (pyCopyText(codeInput.value)) {
                    pyToast('Copied code to clipboard');
                } else {
                    pyToast('Clipboard bridge unavailable');
                }
            }

            document.getElementById('btn-copy-code').addEventListener('click', function() {
                handleCopyFromEditor();
                closeSidebar();
            });
            document.getElementById('btn-paste').addEventListener('click', function() {
                handlePasteToEditor();
                closeSidebar();
            });
            document.getElementById('btn-top-paste').addEventListener('click', handlePasteToEditor);
            document.getElementById('btn-top-copy').addEventListener('click', handleCopyFromEditor);
            document.getElementById('btn-clear-code').addEventListener('click', function() {
                codeInput.value = '';
                updateLineNumbers();
                switchTab('editor');
                closeSidebar();
            });

            document.getElementById('btn-copy-output').addEventListener('click', function() {
                if (window.Omni) {
                    window.Omni.copy(consoleOutput.innerText);
                    window.Omni.toast('Copied output');
                }
            });
            document.getElementById('btn-clear-output').addEventListener('click', function() {
                consoleOutput.innerText = '';
                outputMeta.innerText = '0 chars';
            });

            var replInput = document.getElementById('repl-input');
            var replHistory = document.getElementById('repl-history');
            document.getElementById('btn-repl-send').addEventListener('click', runReplLine);
            replInput.addEventListener('keydown', function(e) {
                if (e.key === 'Enter') {
                    e.preventDefault();
                    runReplLine();
                }
            });

            function runReplLine() {
                var line = replInput.value.trim();
                if (!line) return;
                replInput.value = '';
                replHistory.innerText += line + '\n';
                var wrapped = 'try:\n    __r = eval(' + JSON.stringify(line) + ')\n    if __r is not None: print(repr(__r))\nexcept SyntaxError:\n    exec(' + JSON.stringify(line) + ')\n';
                window.Omni.python.run(wrapped, function(chunk) {
                    replHistory.innerText += chunk;
                }, function(){}).then(function(out) {
                    if (out && !replHistory.innerText.endsWith(out)) replHistory.innerText += out + '\n';
                    replHistory.innerText += '>>> ';
                    replHistory.scrollTop = replHistory.scrollHeight;
                }).catch(function(err) {
                    replHistory.innerText += 'Error: ' + err.message + '\n>>> ';
                    replHistory.scrollTop = replHistory.scrollHeight;
                });
            }

            document.getElementById('btn-clear-repl').addEventListener('click', function() {
                replHistory.innerText = 'Python 3.11 interactive REPL ready.\n>>> ';
            });

            function renderLibrary() {
                var libList = document.getElementById('library-list');
                libList.innerHTML = '';
                var userScripts = [];
                try {
                    userScripts = JSON.parse(localStorage.getItem('nexus_user_scripts') || '[]');
                } catch(_) {}

                var all = STARTER_TEMPLATES.concat(userScripts);
                all.forEach(function(item, idx) {
                    var card = document.createElement('div');
                    card.className = 'p-3 rounded-lg bg-[#161B22] border border-[#30363D] flex items-center justify-between gap-3 hover:border-[#00E5FF] transition cursor-pointer';
                    card.innerHTML = '<div class="flex-1 overflow-hidden">' +
                        '<div class="font-bold text-white text-xs truncate">' + item.title + '</div>' +
                        '<div class="text-[10px] text-[#8B949E] font-mono truncate">' + (item.code.split('\n')[0] || '') + '</div>' +
                        '</div>' +
                        '<div class="flex items-center gap-1.5 shrink-0">' +
                        '<button class="load-btn px-2.5 py-1 rounded bg-[#1F6FEB] text-white font-bold text-xs">Load</button>' +
                        (idx >= STARTER_TEMPLATES.length ? '<button class="del-btn px-2 py-1 rounded bg-[#DA3633] text-white text-xs">✕</button>' : '') +
                        '</div>';

                    card.querySelector('.load-btn').addEventListener('click', function(e) {
                        e.stopPropagation();
                        codeInput.value = item.code;
                        updateLineNumbers();
                        switchTab('editor');
                        if (window.Omni) window.Omni.toast('Loaded ' + item.title);
                    });

                    var del = card.querySelector('.del-btn');
                    if (del) {
                        del.addEventListener('click', function(e) {
                            e.stopPropagation();
                            userScripts = userScripts.filter(function(s) { return s.id !== item.id; });
                            localStorage.setItem('nexus_user_scripts', JSON.stringify(userScripts));
                            renderLibrary();
                        });
                    }
                    libList.appendChild(card);
                });
            }

            document.getElementById('btn-save-lib').addEventListener('click', function() {
                var title = prompt('Enter a title for this script:', 'My Script ' + new Date().toLocaleTimeString());
                if (!title) return;
                var userScripts = [];
                try {
                    userScripts = JSON.parse(localStorage.getItem('nexus_user_scripts') || '[]');
                } catch(_) {}
                userScripts.unshift({
                    id: 'usr_' + Date.now(),
                    title: title,
                    code: codeInput.value
                });
                localStorage.setItem('nexus_user_scripts', JSON.stringify(userScripts));
                renderLibrary();
                closeSidebar();
                if (window.Omni) window.Omni.toast('Saved to Library');
            });

            document.getElementById('btn-new-script').addEventListener('click', function() {
                codeInput.value = '# New Script\nprint("Hello")';
                updateLineNumbers();
                switchTab('editor');
            });

            renderLibrary();

            var toggleWakeLockBtn = document.getElementById('toggle-wakelock-btn');
            var wakeLockBadge = document.getElementById('wakelock-badge');
            var toggleAwakeBtn = document.getElementById('toggle-awake-btn');
            var awakeBadge = document.getElementById('awake-badge');

            toggleWakeLockBtn.addEventListener('click', function() {
                isWakeLockOn = !isWakeLockOn;
                if (isWakeLockOn) {
                    if (window.Omni && window.Omni.wakeLock) window.Omni.wakeLock.acquire('PythonLab');
                    wakeLockBadge.innerText = 'ON';
                    wakeLockBadge.className = 'text-[10px] font-bold text-[#00E5FF]';
                    toggleWakeLockBtn.className = 'w-full flex items-center justify-between px-2.5 py-2 rounded-lg bg-[#00E5FF]/15 border border-[#00E5FF] text-xs font-semibold text-[#00E5FF]';
                    if (window.Omni) window.Omni.toast('Background WakeLock engaged');
                } else {
                    if (window.Omni && window.Omni.wakeLock) window.Omni.wakeLock.release();
                    wakeLockBadge.innerText = 'OFF';
                    wakeLockBadge.className = 'text-[10px] font-bold text-[#8B949E]';
                    toggleWakeLockBtn.className = 'w-full flex items-center justify-between px-2.5 py-2 rounded-lg bg-[#21262D] border border-[#30363D] text-xs font-semibold text-white';
                    if (window.Omni) window.Omni.toast('WakeLock released');
                }
            });

            toggleAwakeBtn.addEventListener('click', function() {
                isKeepAwakeOn = !isKeepAwakeOn;
                if (window.Omni && window.Omni.screen) window.Omni.screen.keepAwake(isKeepAwakeOn);
                awakeBadge.innerText = isKeepAwakeOn ? 'ON' : 'OFF';
                awakeBadge.className = isKeepAwakeOn ? 'text-[10px] font-bold text-[#3FB950]' : 'text-[10px] font-bold text-[#8B949E]';
                toggleAwakeBtn.className = isKeepAwakeOn
                    ? 'w-full flex items-center justify-between px-2.5 py-2 rounded-lg bg-[#3FB950]/15 border border-[#3FB950] text-xs font-semibold text-[#3FB950]'
                    : 'w-full flex items-center justify-between px-2.5 py-2 rounded-lg bg-[#21262D] border border-[#30363D] text-xs font-semibold text-white';
                if (window.Omni) window.Omni.toast(isKeepAwakeOn ? 'Screen keep awake ON' : 'Screen keep awake OFF');
            });

            document.getElementById('btn-flush-runtime').addEventListener('click', function() {
                if (window.Omni) {
                    window.Omni.python.run('import gc, sys, os; gc.collect(); os.chdir("/storage/emulated/0"); print("Python runtime garbage-collected and reset to /storage/emulated/0")', function(){}, function(){}).then(function() {
                        window.Omni.toast('Runtime Flushed & Reset');
                    });
                }
                closeSidebar();
            });
        })();
    </script>
</body>
</html>
""".trimIndent()

val DEFAULT_THREAD_ARCHITECT_PLAYBOOK_HTML = """
<!-- omni-thread-architect-v3 -->
<!DOCTYPE html>
<html lang="en">
<head>
    <meta charset="UTF-8">
    <meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no">
    <title>Thread Architect</title>
    <style>
        *, *::before, *::after { box-sizing: border-box; }
        html, body { margin: 0; padding: 0; height: 100%; background-color: #0D1117; color: #E8EAED; font-family: ui-sans-serif, system-ui, -apple-system, sans-serif; -webkit-tap-highlight-color: transparent; }
        button, input, textarea, select { font: inherit; color: inherit; background: transparent; border: 0; margin: 0; padding: 0; }
        button { cursor: pointer; }
        p { margin: 0; }
        .mono { font-family: ui-monospace, SFMono-Regular, Menlo, Monaco, Consolas, monospace; }
        .hidden { display: none !important; }
        .block { display: block; }
        .flex { display: flex; }
        .grid { display: grid; }
        .grid-cols-2 { grid-template-columns: repeat(2, minmax(0, 1fr)); }
        .flex-col { flex-direction: column; }
        .flex-wrap { flex-wrap: wrap; }
        .flex-1 { flex: 1 1 0%; min-height: 0; }
        .shrink-0 { flex-shrink: 0; }
        .items-center { align-items: center; }
        .items-end { align-items: flex-end; }
        .justify-between { justify-content: space-between; }
        .justify-start { justify-content: flex-start; }
        .justify-end { justify-content: flex-end; }
        .relative { position: relative; }
        .fixed { position: fixed; }
        .bottom-0 { bottom: 0; }
        .left-0 { left: 0; }
        .right-0 { right: 0; }
        .h-screen { height: 100vh; height: 100dvh; }
        .h-full { height: 100%; }
        .h-11 { height: 2.75rem; }
        .w-full { width: 100%; }
        .w-2 { width: 0.5rem; }
        .h-2 { height: 0.5rem; }
        .min-w-0 { min-width: 0; }
        .max-w-\[90\%\] { max-width: 90%; }
        .max-w-\[110px\] { max-width: 110px; }
        .overflow-hidden { overflow: hidden; }
        .overflow-y-auto { overflow-y: auto; }
        .overflow-x-auto { overflow-x: auto; }
        .p-2 { padding: 0.5rem; }
        .p-2\.5 { padding: 0.625rem; }
        .p-3 { padding: 0.75rem; }
        .px-1\.5 { padding-left: 0.375rem; padding-right: 0.375rem; }
        .px-2 { padding-left: 0.5rem; padding-right: 0.5rem; }
        .px-2\.5 { padding-left: 0.625rem; padding-right: 0.625rem; }
        .px-3 { padding-left: 0.75rem; padding-right: 0.75rem; }
        .py-0\.5 { padding-top: 0.125rem; padding-bottom: 0.125rem; }
        .py-1 { padding-top: 0.25rem; padding-bottom: 0.25rem; }
        .py-1\.5 { padding-top: 0.375rem; padding-bottom: 0.375rem; }
        .py-2 { padding-top: 0.5rem; padding-bottom: 0.5rem; }
        .py-2\.5 { padding-top: 0.625rem; padding-bottom: 0.625rem; }
        .pt-0 { padding-top: 0; }
        .pt-3 { padding-top: 0.75rem; }
        .pb-24 { padding-bottom: 6rem; }
        .mt-1 { margin-top: 0.25rem; }
        .mb-1 { margin-bottom: 0.25rem; }
        .mb-1\.5 { margin-bottom: 0.375rem; }
        .gap-1 { gap: 0.25rem; }
        .gap-1\.5 { gap: 0.375rem; }
        .gap-2 { gap: 0.5rem; }
        .space-y-1\.5 > * + * { margin-top: 0.375rem; }
        .space-y-2 > * + * { margin-top: 0.5rem; }
        .space-y-2\.5 > * + * { margin-top: 0.625rem; }
        .space-y-3 > * + * { margin-top: 0.75rem; }
        .text-\[9px\] { font-size: 9px; line-height: 12px; }
        .text-\[10px\] { font-size: 10px; line-height: 14px; }
        .text-\[11px\] { font-size: 11px; line-height: 15px; }
        .text-xs { font-size: 0.75rem; line-height: 1rem; }
        .text-sm { font-size: 0.875rem; line-height: 1.25rem; }
        .text-base { font-size: 1rem; line-height: 1.5rem; }
        .font-bold { font-weight: 700; }
        .font-semibold { font-weight: 600; }
        .uppercase { text-transform: uppercase; }
        .text-left { text-align: left; }
        .truncate { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
        .whitespace-pre-wrap { white-space: pre-wrap; }
        .leading-4 { line-height: 1rem; }
        .leading-5 { line-height: 1.25rem; }
        .resize-none { resize: none; }
        .resize-y { resize: vertical; }
        .outline-none { outline: none; }
        .cursor-pointer { cursor: pointer; }
        .border { border: 1px solid #30363D; }
        .border-b { border-bottom: 1px solid #30363D; }
        .border-b-2 { border-bottom: 2px solid #00E5FF; }
        .border-t { border-top: 1px solid #30363D; }
        .rounded-md { border-radius: 0.375rem; }
        .rounded-lg { border-radius: 0.5rem; }
        .rounded-xl { border-radius: 0.75rem; }
        .rounded-full { border-radius: 9999px; }
        .backdrop-blur { backdrop-filter: blur(8px); -webkit-backdrop-filter: blur(8px); }
        .bg-\[\#010409\] { background-color: #010409; }
        .bg-\[\#0D1117\] { background-color: #0D1117; }
        .bg-\[\#161B22\] { background-color: #161B22; }
        .bg-\[\#161B22\]\/95 { background-color: rgba(22,27,34,0.95); }
        .bg-\[\#21262D\] { background-color: #21262D; }
        .bg-\[\#00E5FF\] { background-color: #00E5FF; }
        .bg-\[\#00E5FF\]\/15 { background-color: rgba(0,229,255,0.15); }
        .bg-\[\#1F6FEB\] { background-color: #1F6FEB; }
        .bg-\[\#1F6FEB\]\/20 { background-color: rgba(31,111,235,0.2); }
        .bg-\[\#1F6FEB\]\/25 { background-color: rgba(31,111,235,0.25); }
        .bg-\[\#238636\] { background-color: #238636; }
        .bg-\[\#238636\]\/20 { background-color: rgba(35,134,54,0.2); }
        .bg-\[\#238636\]\/25 { background-color: rgba(35,134,54,0.25); }
        .bg-\[\#3FB950\] { background-color: #3FB950; }
        .bg-\[\#D29922\]\/20 { background-color: rgba(210,153,34,0.2); }
        .bg-\[\#E3B341\] { background-color: #E3B341; }
        .bg-\[\#DA3633\]\/20 { background-color: rgba(218,54,51,0.2); }
        .bg-\[\#DA3633\]\/25 { background-color: rgba(218,54,51,0.25); }
        .bg-\[\#F85149\] { background-color: #F85149; }
        .text-white { color: #FFFFFF; }
        .text-\[\#0D1117\] { color: #0D1117; }
        .text-\[\#00E5FF\] { color: #00E5FF; }
        .text-\[\#8AB4F8\] { color: #8AB4F8; }
        .text-\[\#58A6FF\] { color: #58A6FF; }
        .text-\[\#7EE787\] { color: #7EE787; }
        .text-\[\#3FB950\] { color: #3FB950; }
        .text-\[\#E3B341\] { color: #E3B341; }
        .text-\[\#F85149\] { color: #F85149; }
        .text-\[\#E8EAED\] { color: #E8EAED; }
        .text-\[\#C9D1D9\] { color: #C9D1D9; }
        .text-\[\#8B949E\] { color: #8B949E; }
        .border-\[\#21262D\] { border-color: #21262D; }
        .border-\[\#30363D\] { border-color: #30363D; }
        .border-\[\#00E5FF\] { border-color: #00E5FF; }
        .border-\[\#00E5FF\]\/60 { border-color: rgba(0,229,255,0.6); }
        .border-\[\#58A6FF\]\/50 { border-color: rgba(88,166,255,0.5); }
        .border-\[\#3FB950\]\/40 { border-color: rgba(63,185,80,0.4); }
        .border-\[\#3FB950\]\/50 { border-color: rgba(63,185,80,0.5); }
        .border-\[\#E3B341\]\/50 { border-color: rgba(227,179,65,0.5); }
        .border-\[\#F85149\]\/50 { border-color: rgba(248,81,73,0.5); }
        .border-\[\#58A6FF\]\/40 { border-color: rgba(88,166,255,0.4); }
        .focus\:border-\[\#00E5FF\]:focus { border-color: #00E5FF; }
        .accent-\[\#00E5FF\] { accent-color: #00E5FF; }
        .accent-\[\#3FB950\] { accent-color: #3FB950; }
        .transition { transition: all 150ms ease; }
        .active\:scale-95:active { transform: scale(0.95); }
        ::-webkit-scrollbar { width: 5px; height: 5px; }
        ::-webkit-scrollbar-thumb { background: #30363D; border-radius: 3px; }
    </style>
</head>
<body class="flex flex-col h-screen overflow-hidden text-xs">
    <header class="flex items-center justify-between px-3 h-11 bg-[#161B22] border-b border-[#30363D] shrink-0">
        <div class="flex items-center gap-2 min-w-0">
            <span class="text-base">🧩</span>
            <span class="font-bold text-sm text-[#00E5FF] truncate">Thread Architect</span>
            <span id="status-pill" class="px-2 py-0.5 text-[10px] font-bold rounded-full bg-[#21262D] text-[#8B949E] border border-[#30363D] shrink-0">Idle</span>
        </div>
        <span id="session-badge" class="text-[10px] text-[#8B949E] mono truncate max-w-[110px]">No session</span>
    </header>

    <nav class="flex bg-[#161B22] border-b border-[#30363D] shrink-0">
        <button data-tab="builder" class="tab-btn flex-1 py-2 font-bold text-[#00E5FF] border-b-2 border-[#00E5FF]">Builder</button>
        <button data-tab="json" class="tab-btn flex-1 py-2 font-semibold text-[#8B949E]">JSON</button>
        <button data-tab="chat" class="tab-btn flex-1 py-2 font-semibold text-[#8B949E]">Chat</button>
        <button data-tab="presets" class="tab-btn flex-1 py-2 font-semibold text-[#8B949E]">Presets</button>
    </nav>

    <main class="flex-1 overflow-y-auto relative">
        <!-- BUILDER TAB -->
        <section id="tab-builder" class="tab-panel p-3 pb-24 space-y-3">
            <div class="rounded-xl bg-[#161B22] border border-[#30363D] overflow-hidden">
                <button id="btn-toggle-cfg" class="w-full flex items-center justify-between px-3 py-2.5 text-left font-bold text-[#E8EAED]">
                    <span>⚙️ Session & Model Parameters</span>
                    <span id="cfg-arrow" class="text-[#8B949E]">▼</span>
                </button>
                <div id="cfg-body" class="p-3 pt-0 space-y-2.5 border-t border-[#21262D]">
                    <div>
                        <div class="flex items-center justify-between mb-1">
                            <label class="text-[10px] font-bold uppercase text-[#8AB4F8]">Preferred Profile</label>
                            <button id="btn-refresh-profiles" class="text-[10px] text-[#00E5FF]">↻ Refresh</button>
                        </div>
                        <div id="profile-list" class="flex flex-wrap gap-1.5"></div>
                    </div>

                    <div class="grid grid-cols-2 gap-2">
                        <div>
                            <label class="block text-[10px] font-bold uppercase text-[#8AB4F8] mb-1">Model</label>
                            <select id="cfg-model-preset" class="w-full px-2 py-1.5 rounded-lg bg-[#0D1117] border border-[#30363D] text-xs outline-none">
                                <option value="">Default (Studio)</option>
                                <option value="gemini-2.5-flash">gemini-2.5-flash</option>
                                <option value="gemini-2.5-pro">gemini-2.5-pro</option>
                                <option value="gemini-3-flash-preview">gemini-3-flash-preview</option>
                                <option value="gemini-3-pro-preview">gemini-3-pro-preview</option>
                                <option value="custom">Custom slug...</option>
                            </select>
                        </div>
                        <div>
                            <label class="block text-[10px] font-bold uppercase text-[#8AB4F8] mb-1">Thinking</label>
                            <select id="cfg-thinking" class="w-full px-2 py-1.5 rounded-lg bg-[#0D1117] border border-[#30363D] text-xs outline-none">
                                <option value="Default">Default</option>
                                <option value="High">High</option>
                                <option value="Low">Low</option>
                                <option value="Minimal">Minimal</option>
                            </select>
                        </div>
                    </div>

                    <div id="custom-model-wrap" class="hidden">
                        <input id="cfg-model-custom" type="text" placeholder="e.g. gemini-2.5-flash-preview" class="w-full px-2.5 py-1.5 rounded-lg bg-[#0D1117] border border-[#30363D] text-xs mono outline-none">
                    </div>

                    <div class="grid grid-cols-2 gap-2 items-center">
                        <div>
                            <label class="block text-[10px] font-bold uppercase text-[#8AB4F8] mb-1">Temperature (Optional)</label>
                            <input id="cfg-temp" type="number" step="0.1" min="0" max="2" placeholder="Default" class="w-full px-2.5 py-1.5 rounded-lg bg-[#0D1117] border border-[#30363D] text-xs outline-none">
                        </div>
                        <div class="space-y-1.5 pt-3">
                            <label class="flex items-center gap-2 cursor-pointer">
                                <input id="cfg-temp-chat" type="checkbox" checked class="accent-[#00E5FF]">
                                <span class="font-semibold text-[#C9D1D9]">Temporary Chat</span>
                            </label>
                            <label class="flex items-center gap-2 cursor-pointer">
                                <input id="cfg-safe-pacing" type="checkbox" checked class="accent-[#3FB950]">
                                <span class="font-semibold text-[#3FB950]">Safe Pacing Guard</span>
                            </label>
                        </div>
                    </div>

                    <div>
                        <label class="block text-[10px] font-bold uppercase text-[#8AB4F8] mb-1">System Title (Optional)</label>
                        <input id="cfg-sys-title" type="text" placeholder="e.g. Kotlin Debugger" class="w-full px-2.5 py-1.5 rounded-lg bg-[#0D1117] border border-[#30363D] text-xs outline-none">
                    </div>
                    <div>
                        <label class="block text-[10px] font-bold uppercase text-[#8AB4F8] mb-1">System Prompt (Optional)</label>
                        <textarea id="cfg-sys-prompt" rows="2" placeholder="Optional instructions injected cleanly with your thread..." class="w-full px-2.5 py-1.5 rounded-lg bg-[#0D1117] border border-[#30363D] text-xs outline-none"></textarea>
                    </div>
                </div>
            </div>

            <div class="flex items-center justify-between">
                <div class="font-bold text-[#E8EAED]">Synthetic Turns (<span id="turn-count">0</span>)</div>
                <div class="flex items-center gap-1">
                    <button id="btn-add-user" class="px-2 py-1 rounded-lg bg-[#1F6FEB]/25 border border-[#58A6FF]/50 text-[#8AB4F8] font-bold">+ User</button>
                    <button id="btn-add-model" class="px-2 py-1 rounded-lg bg-[#238636]/25 border border-[#3FB950]/50 text-[#7EE787] font-bold">+ Model</button>
                    <button id="btn-add-pair" class="px-2 py-1 rounded-lg bg-[#21262D] border border-[#30363D] text-[#E8EAED] font-semibold">+ Pair</button>
                    <button id="btn-clear-turns" class="px-2 py-1 rounded-lg bg-[#DA3633]/20 text-[#F85149] font-semibold">Clear</button>
                </div>
            </div>

            <div id="turns-container" class="space-y-2"></div>

            <p class="text-[10px] text-[#8B949E] leading-4">
                Tip: If your thread ends with a <b>User</b> message, <b>Open in Studio</b> loads the earlier history and leaves that last message inside the prompt box ready for you to hit Run.
            </p>
        </section>

        <!-- JSON TAB -->
        <section id="tab-json" class="tab-panel hidden p-3 space-y-2.5">
            <div class="text-[11px] text-[#8B949E]">
                Accepts full Thread Architect JSON, a simple <b>[{role, text}]</b> array, or official Gemini API <b>{contents: [{role, parts:[{text}]}]}</b> JSON.
            </div>
            <div class="flex flex-wrap gap-1.5">
                <button id="btn-json-paste" class="px-2.5 py-1.5 rounded-lg bg-[#21262D] border border-[#30363D] text-[#00E5FF] font-bold">📋 Paste</button>
                <button id="btn-json-apply" class="px-2.5 py-1.5 rounded-lg bg-[#238636] text-white font-bold">⬇ Apply to Builder</button>
                <button id="btn-json-from-builder" class="px-2.5 py-1.5 rounded-lg bg-[#1F6FEB] text-white font-bold">⬆ Load Builder</button>
                <button id="btn-json-copy" class="px-2.5 py-1.5 rounded-lg bg-[#21262D] border border-[#30363D] text-[#C9D1D9] font-semibold">📄 Copy</button>
            </div>
            <textarea id="json-editor" spellcheck="false" rows="18" class="w-full p-2.5 rounded-xl bg-[#010409] border border-[#30363D] focus:border-[#00E5FF] mono text-[11px] text-[#C9D1D9] outline-none leading-4" placeholder='{"model":"gemini-2.5-flash","temporaryChat":true,"sysPrompt":"You are concise.","turns":[{"role":"user","text":"Hi"},{"role":"model","text":"Hello!"}]}'></textarea>
            <div id="json-status" class="text-[11px] text-[#8B949E]"></div>
        </section>

        <!-- CHAT TAB -->
        <section id="tab-chat" class="tab-panel hidden flex flex-col h-full">
            <div class="flex items-center gap-1.5 px-3 py-2 bg-[#161B22] border-b border-[#21262D] overflow-x-auto shrink-0">
                <button id="btn-chat-swap" class="px-2.5 py-1 rounded-lg bg-[#00E5FF]/15 border border-[#00E5FF]/60 text-[#00E5FF] font-bold shrink-0">🔄 Swap Thread</button>
                <button id="btn-chat-export" class="px-2.5 py-1 rounded-lg bg-[#21262D] border border-[#30363D] text-[#C9D1D9] font-semibold shrink-0">📤 Export JSON</button>
                <button id="btn-chat-open-tab" class="px-2.5 py-1 rounded-lg bg-[#1F6FEB]/25 border border-[#58A6FF]/50 text-[#8AB4F8] font-semibold shrink-0">🌐 Open in Studio</button>
                <button id="btn-chat-close" class="px-2.5 py-1 rounded-lg bg-[#DA3633]/20 text-[#F85149] font-semibold shrink-0">✕ Close</button>
            </div>
            <div id="chat-messages" class="flex-1 overflow-y-auto p-3 space-y-2.5"></div>
            <div class="flex items-end gap-2 p-2.5 bg-[#161B22] border-t border-[#30363D] shrink-0">
                <textarea id="chat-input" rows="2" placeholder="Continue this thread..." class="flex-1 px-2.5 py-1.5 rounded-lg bg-[#0D1117] border border-[#30363D] focus:border-[#00E5FF] text-xs outline-none resize-none"></textarea>
                <button id="btn-chat-send" class="px-3 py-2 rounded-lg bg-[#00E5FF] text-[#0D1117] font-bold">Send</button>
            </div>
        </section>

        <!-- PRESETS TAB -->
        <section id="tab-presets" class="tab-panel hidden p-3 space-y-3">
            <div class="flex gap-2">
                <input id="preset-name" type="text" placeholder="Preset name (e.g. Kotlin Debug SIM)" class="flex-1 px-2.5 py-1.5 rounded-lg bg-[#161B22] border border-[#30363D] text-xs outline-none">
                <button id="btn-save-preset" class="px-3 py-1.5 rounded-lg bg-[#238636] text-white font-bold">💾 Save</button>
            </div>
            <div id="presets-list" class="space-y-2"></div>
        </section>
    </main>

    <div id="launch-bar" class="fixed bottom-0 left-0 right-0 flex gap-2 p-2.5 bg-[#161B22]/95 border-t border-[#30363D] backdrop-blur">
        <button id="btn-launch-headless" class="flex-1 py-2.5 rounded-xl bg-[#00E5FF] text-[#0D1117] font-bold text-xs active:scale-95 transition">⚡ Chat Here (SIM Swap)</button>
        <button id="btn-launch-visible" class="flex-1 py-2.5 rounded-xl bg-[#1F6FEB] text-white font-bold text-xs active:scale-95 transition">🌐 Open in Studio</button>
    </div>

    <script>
        (function() {
            var STORAGE_KEY = 'omni_thread_architect_presets_v1';
            var activeTab = 'builder';
            var profiles = [];
            var selectedProfile = 'default';
            var activeSession = null;
            var activeSessionMeta = null;
            var isBusy = false;
            var chatHistory = [];
            var turns = [
                { role: 'user', text: 'I am debugging an Android app where my background thread stops updating the UI.' },
                { role: 'model', text: 'Most likely you are updating UI views off the main thread or holding a stale reference. Share the snippet and I will pinpoint it.' }
            ];

            var STARTER_PRESETS = [
                {
                    id: 'starter_debug',
                    title: '🛠️ Kotlin Debug SIM',
                    data: {
                        model: '',
                        thinkingLevel: 'Default',
                        temporaryChat: true,
                        safePacing: true,
                        sysTitle: 'Kotlin Debugger',
                        sysPrompt: 'Be concise, direct, and pinpoint the exact root cause first.',
                        turns: [
                            { role: 'user', text: 'I am debugging an Android WebView issue where callbacks stop firing after page swap.' },
                            { role: 'model', text: 'Check whether the JavascriptInterface or state object was re-bound after swap. Paste the offending snippet.' }
                        ]
                    }
                },
                {
                    id: 'starter_story',
                    title: '🎬 Sci-Fi Writers Room SIM',
                    data: {
                        model: '',
                        thinkingLevel: 'Default',
                        temporaryChat: true,
                        safePacing: true,
                        sysTitle: 'Story Co-Pilot',
                        sysPrompt: 'Write punchy dialogue with strong pacing and zero filler.',
                        turns: [
                            { role: 'user', text: 'Our captain just discovered the distress beacon is coming from her own ship.' },
                            { role: 'model', text: 'Good hook. Open on the radar echo matching her hull ID, then cut to the empty cryo pod.' }
                        ]
                    }
                }
            ];

            function el(id) { return document.getElementById(id); }

            function esc(str) {
                return String(str || '').replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;');
            }

            function setStatus(txt, tone) {
                var p = el('status-pill');
                p.innerText = txt;
                var cls = 'bg-[#21262D] text-[#8B949E] border-[#30363D]';
                if (tone === 'ok') cls = 'bg-[#238636]/20 text-[#3FB950] border-[#3FB950]/50';
                else if (tone === 'warn') cls = 'bg-[#D29922]/20 text-[#E3B341] border-[#E3B341]/50';
                else if (tone === 'err') cls = 'bg-[#DA3633]/20 text-[#F85149] border-[#F85149]/50';
                else if (tone === 'info') cls = 'bg-[#1F6FEB]/20 text-[#58A6FF] border-[#58A6FF]/50';
                p.className = 'px-2 py-0.5 text-[10px] font-bold rounded-full border shrink-0 ' + cls;
            }

            function toast(msg) {
                try { if (window.Omni) window.Omni.toast(msg); } catch(_) {}
            }

            function switchTab(tabId) {
                activeTab = tabId;
                document.querySelectorAll('.tab-btn').forEach(function(b) {
                    var on = b.getAttribute('data-tab') === tabId;
                    b.className = 'tab-btn flex-1 py-2 ' + (on ? 'font-bold text-[#00E5FF] border-b-2 border-[#00E5FF]' : 'font-semibold text-[#8B949E]');
                });
                document.querySelectorAll('.tab-panel').forEach(function(p) {
                    p.classList.add('hidden');
                });
                el('tab-' + tabId).classList.remove('hidden');
                el('launch-bar').classList.toggle('hidden', tabId !== 'builder');
                if (tabId === 'json') {
                    el('json-editor').value = JSON.stringify(collectConfig(true), null, 2);
                }
            }

            document.querySelectorAll('.tab-btn').forEach(function(b) {
                b.addEventListener('click', function() { switchTab(b.getAttribute('data-tab')); });
            });

            el('btn-toggle-cfg').addEventListener('click', function() {
                var body = el('cfg-body');
                var hidden = body.classList.toggle('hidden');
                el('cfg-arrow').innerText = hidden ? '▶' : '▼';
            });

            el('cfg-model-preset').addEventListener('change', function() {
                el('custom-model-wrap').classList.toggle('hidden', this.value !== 'custom');
            });

            function getSelectedModel() {
                var preset = el('cfg-model-preset').value;
                return preset === 'custom' ? el('cfg-model-custom').value.trim() : preset;
            }

            function setModelValue(m) {
                var sel = el('cfg-model-preset');
                var opts = Array.from(sel.options).map(function(o) { return o.value; });
                if (!m || opts.indexOf(m) !== -1) {
                    sel.value = m || '';
                    el('custom-model-wrap').classList.add('hidden');
                } else {
                    sel.value = 'custom';
                    el('cfg-model-custom').value = m;
                    el('custom-model-wrap').classList.remove('hidden');
                }
            }

            function collectConfig(includeTurns) {
                var tempRaw = el('cfg-temp').value.trim();
                var cfg = {
                    profile: selectedProfile,
                    model: getSelectedModel(),
                    thinkingLevel: el('cfg-thinking').value,
                    temporaryChat: !!el('cfg-temp-chat').checked,
                    safePacing: !!el('cfg-safe-pacing').checked,
                    sysTitle: el('cfg-sys-title').value.trim(),
                    sysPrompt: el('cfg-sys-prompt').value.trim()
                };
                if (tempRaw !== '' && !isNaN(Number(tempRaw))) {
                    cfg.temperature = Number(tempRaw);
                }
                if (includeTurns) {
                    cfg.turns = turns.filter(function(t) { return t && String(t.text || '').trim().length > 0; }).map(function(t) {
                        return { role: t.role === 'model' ? 'model' : 'user', text: String(t.text) };
                    });
                }
                return cfg;
            }

            function applyConfig(obj) {
                if (obj.profile) selectedProfile = String(obj.profile);
                if (obj.model !== undefined) setModelValue(String(obj.model || ''));
                if (obj.thinkingLevel) el('cfg-thinking').value = String(obj.thinkingLevel);
                if (typeof obj.temporaryChat === 'boolean') el('cfg-temp-chat').checked = obj.temporaryChat;
                if (typeof obj.safePacing === 'boolean') el('cfg-safe-pacing').checked = obj.safePacing;
                if (obj.sysTitle !== undefined) el('cfg-sys-title').value = String(obj.sysTitle || '');
                if (obj.sysPrompt !== undefined) el('cfg-sys-prompt').value = String(obj.sysPrompt || '');
                if (obj.temperature !== undefined && obj.temperature !== null) el('cfg-temp').value = String(obj.temperature);
                else if (obj.temperature === null) el('cfg-temp').value = '';
                if (Array.isArray(obj.turns)) turns = obj.turns.map(function(t) {
                    return { role: (t.role === 'model' || t.role === 'assistant') ? 'model' : 'user', text: String(t.text || '') };
                });
                renderProfiles();
                renderTurns();
            }

            function parseAnyThreadJson(rawText) {
                var data = JSON.parse(rawText);
                var result = { turns: [] };
                function extractPartsText(parts) {
                    if (!Array.isArray(parts)) return '';
                    return parts.map(function(p) {
                        if (typeof p === 'string') return p;
                        if (p && typeof p.text === 'string') return p.text;
                        return '';
                    }).filter(Boolean).join('\n');
                }
                function normalizeTurns(list) {
                    var out = [];
                    var sysAccum = [];
                    var skippedThoughts = 0;
                    for (var i = 0; i < list.length; i++) {
                        var item = list[i];
                        if (!item) continue;
                        if (item.thought === true) { skippedThoughts++; continue; }
                        var role = String(item.role || 'user').toLowerCase();
                        var txt = (typeof item.text === 'string') ? item.text : (Array.isArray(item.parts) ? extractPartsText(item.parts) : (typeof item.content === 'string' ? item.content : ''));
                        if (!txt.trim()) continue;
                        if (role === 'system') {
                            sysAccum.push(txt);
                        } else {
                            out.push({ role: (role === 'model' || role === 'assistant') ? 'model' : 'user', text: txt });
                        }
                    }
                    return { turns: out, sys: sysAccum.join('\n\n'), skippedThoughts: skippedThoughts };
                }

                if (Array.isArray(data)) {
                    var normArr = normalizeTurns(data);
                    result.turns = normArr.turns;
                    result.skippedThoughts = normArr.skippedThoughts;
                    if (normArr.sys) result.sysPrompt = normArr.sys;
                    return result;
                }

                if (data.profile) result.profile = String(data.profile);
                if (data.model) result.model = String(data.model).replace(/^models\//, '');
                if (data.thinkingLevel) result.thinkingLevel = String(data.thinkingLevel);
                if (typeof data.temporaryChat === 'boolean') result.temporaryChat = data.temporaryChat;
                if (typeof data.safePacing === 'boolean') result.safePacing = data.safePacing;
                if (data.sysTitle) result.sysTitle = String(data.sysTitle);
                if (data.sysPrompt) result.sysPrompt = String(data.sysPrompt);
                if (typeof data.systemInstruction === 'string') result.sysPrompt = data.systemInstruction;
                else if (data.systemInstruction && Array.isArray(data.systemInstruction.parts)) result.sysPrompt = extractPartsText(data.systemInstruction.parts);
                if (data.temperature !== undefined) result.temperature = data.temperature;
                else if (data.generationConfig && data.generationConfig.temperature !== undefined) result.temperature = data.generationConfig.temperature;

                var listSrc = Array.isArray(data.turns) ? data.turns : (Array.isArray(data.contents) ? data.contents : (Array.isArray(data.messages) ? data.messages : []));
                var norm = normalizeTurns(listSrc);
                result.turns = norm.turns;
                result.skippedThoughts = norm.skippedThoughts;
                if (!result.sysPrompt && norm.sys) result.sysPrompt = norm.sys;
                return result;
            }

            function renderProfiles() {
                var box = el('profile-list');
                box.innerHTML = '';
                var list = profiles.length > 0 ? profiles : [{ id: 'default', name: 'Default', isAvailable: true, promptsSentToday: 0 }];
                list.forEach(function(p) {
                    var active = p.id === selectedProfile;
                    var dot = p.needsVerification ? 'bg-[#F85149]' : (p.isQuotaExhausted ? 'bg-[#E3B341]' : 'bg-[#3FB950]');
                    var label = p.needsVerification ? 'Verify' : (p.isQuotaExhausted ? 'Quota' : String(p.promptsSentToday || 0) + 't');
                    var btn = document.createElement('button');
                    btn.className = 'flex items-center gap-1.5 px-2.5 py-1 rounded-lg border text-[11px] ' +
                        (active ? 'bg-[#00E5FF]/15 border-[#00E5FF] text-white font-bold' : 'bg-[#0D1117] border-[#30363D] text-[#C9D1D9]');
                    btn.innerHTML = '<span class="w-2 h-2 rounded-full ' + dot + '"></span><span>' + esc(p.name) + '</span><span class="text-[9px] text-[#8B949E]">' + label + '</span>';
                    btn.onclick = function() {
                        selectedProfile = p.id;
                        renderProfiles();
                    };
                    box.appendChild(btn);
                });
            }

            function refreshProfiles() {
                if (!window.Omni || !window.Omni.profiles) return;
                window.Omni.profiles.list().then(function(list) {
                    profiles = Array.isArray(list) ? list : [];
                    if (profiles.length > 0 && !profiles.some(function(p) { return p.id === selectedProfile; })) {
                        var healthy = profiles.find(function(p) { return p.isAvailable; }) || profiles[0];
                        selectedProfile = healthy.id;
                    }
                    renderProfiles();
                }).catch(function() { renderProfiles(); });
            }

            function renderTurns() {
                el('turn-count').innerText = String(turns.length);
                var box = el('turns-container');
                box.innerHTML = '';
                turns.forEach(function(t, idx) {
                    var isModel = t.role === 'model';
                    var card = document.createElement('div');
                    card.className = 'p-2.5 rounded-xl bg-[#161B22] border ' + (isModel ? 'border-[#3FB950]/40' : 'border-[#58A6FF]/40');
                    card.innerHTML =
                        '<div class="flex items-center justify-between mb-1.5">' +
                            '<button class="role-btn px-2 py-0.5 rounded-md text-[10px] font-bold ' +
                                (isModel ? 'bg-[#238636]/25 text-[#7EE787]' : 'bg-[#1F6FEB]/25 text-[#8AB4F8]') + '">' +
                                (isModel ? '🤖 MODEL' : '🧑 USER') + ' #' + (idx + 1) + ' ⇄</button>' +
                            '<div class="flex items-center gap-1">' +
                                '<button class="up-btn px-1.5 py-0.5 rounded bg-[#21262D] text-[#C9D1D9]">↑</button>' +
                                '<button class="dn-btn px-1.5 py-0.5 rounded bg-[#21262D] text-[#C9D1D9]">↓</button>' +
                                '<button class="del-btn px-1.5 py-0.5 rounded bg-[#DA3633]/20 text-[#F85149]">✕</button>' +
                            '</div>' +
                        '</div>' +
                        '<textarea rows="2" class="txt-box w-full px-2 py-1.5 rounded-lg bg-[#0D1117] border border-[#30363D] focus:border-[#00E5FF] text-xs outline-none resize-y" placeholder="Message text..."></textarea>';

                    var ta = card.querySelector('.txt-box');
                    ta.value = t.text || '';
                    ta.addEventListener('input', function() { turns[idx].text = ta.value; });

                    card.querySelector('.role-btn').onclick = function() {
                        turns[idx].role = isModel ? 'user' : 'model';
                        renderTurns();
                    };
                    card.querySelector('.up-btn').onclick = function() {
                        if (idx > 0) { var tmp = turns[idx - 1]; turns[idx - 1] = turns[idx]; turns[idx] = tmp; renderTurns(); }
                    };
                    card.querySelector('.dn-btn').onclick = function() {
                        if (idx < turns.length - 1) { var tmp = turns[idx + 1]; turns[idx + 1] = turns[idx]; turns[idx] = tmp; renderTurns(); }
                    };
                    card.querySelector('.del-btn').onclick = function() {
                        turns.splice(idx, 1);
                        renderTurns();
                    };
                    box.appendChild(card);
                });
            }

            el('btn-add-user').onclick = function() { turns.push({ role: 'user', text: '' }); renderTurns(); };
            el('btn-add-model').onclick = function() { turns.push({ role: 'model', text: '' }); renderTurns(); };
            el('btn-add-pair').onclick = function() { turns.push({ role: 'user', text: '' }); turns.push({ role: 'model', text: '' }); renderTurns(); };
            el('btn-clear-turns').onclick = function() { turns = []; renderTurns(); };
            el('btn-refresh-profiles').onclick = refreshProfiles;

            el('btn-json-paste').onclick = function() {
                var clip = window.Omni ? window.Omni.getClipboard() : '';
                if (!clip) return toast('Clipboard is empty');
                el('json-editor').value = clip;
                el('json-status').innerText = 'Pasted ' + clip.length + ' chars. Tap Apply to Builder.';
                el('json-status').className = 'text-[11px] text-[#00E5FF]';
            };
            el('btn-json-apply').onclick = function() {
                try {
                    var parsed = parseAnyThreadJson(el('json-editor').value);
                    applyConfig(parsed);
                    var thoughtNote = parsed.skippedThoughts > 0 ? (' (skipped ' + parsed.skippedThoughts + ' thinking turn(s))') : '';
                    el('json-status').innerText = '✅ Imported ' + parsed.turns.length + ' turn(s) into Builder!' + thoughtNote;
                    el('json-status').className = 'text-[11px] text-[#3FB950]';
                    toast('Imported ' + parsed.turns.length + ' turn(s)');
                } catch(e) {
                    el('json-status').innerText = '❌ Invalid JSON: ' + e.message;
                    el('json-status').className = 'text-[11px] text-[#F85149]';
                }
            };
            el('btn-json-from-builder').onclick = function() {
                el('json-editor').value = JSON.stringify(collectConfig(true), null, 2);
                el('json-status').innerText = 'Loaded current Builder state.';
                el('json-status').className = 'text-[11px] text-[#8B949E]';
            };
            el('btn-json-copy').onclick = function() {
                if (window.Omni) window.Omni.copy(el('json-editor').value);
                toast('Copied JSON');
            };

            function renderChat() {
                var box = el('chat-messages');
                box.innerHTML = '';
                chatHistory.forEach(function(m) {
                    var isModel = m.role === 'model';
                    var row = document.createElement('div');
                    row.className = 'flex ' + (isModel ? 'justify-start' : 'justify-end');
                    var bubble = document.createElement('div');
                    bubble.className = 'max-w-[90%] rounded-xl px-3 py-2 text-xs whitespace-pre-wrap leading-5 border ' +
                        (isModel ? 'bg-[#161B22] border-[#30363D] text-[#E8EAED]' : 'bg-[#1F6FEB]/25 border-[#58A6FF]/50 text-[#E8EAED]');
                    var html = '<div class="text-[9px] font-bold uppercase mb-1 ' + (isModel ? 'text-[#7EE787]' : 'text-[#8AB4F8]') + '">' + (isModel ? 'Model' : 'User') + '</div>';
                    if (m.thoughts) {
                        html += '<details class="mb-1.5 text-[10px] text-[#8B949E]"><summary class="cursor-pointer font-semibold">🧠 Reasoning</summary><div class="mt-1 mono whitespace-pre-wrap">' + esc(m.thoughts) + '</div></details>';
                    }
                    html += '<div>' + esc(m.text || (m.streaming ? 'Thinking...' : '')) + '</div>';
                    bubble.innerHTML = html;
                    row.appendChild(bubble);
                    box.appendChild(row);
                });
                box.scrollTop = box.scrollHeight;
            }

            async function ensureHeadlessSession(cfg) {
                var sameBoot = activeSession && activeSessionMeta &&
                    activeSessionMeta.profile === cfg.profile &&
                    activeSessionMeta.model === cfg.model &&
                    activeSessionMeta.temporaryChat === cfg.temporaryChat;
                if (sameBoot) return activeSession;
                if (activeSession) {
                    try { await activeSession.close(); } catch(_) {}
                    activeSession = null;
                    activeSessionMeta = null;
                }
                setStatus('Warming...', 'warn');
                el('session-badge').innerText = 'Booting ' + cfg.profile;
                var s = await window.Omni.studio.createSession({
                    profile: cfg.profile,
                    model: cfg.model,
                    temporaryChat: cfg.temporaryChat
                });
                activeSession = s;
                activeSessionMeta = { profile: s.profile, model: cfg.model, temporaryChat: cfg.temporaryChat, sysKey: '' };
                el('session-badge').innerText = s.profile + ' • warm';
                return s;
            }

            async function launchHeadlessSwap() {
                if (isBusy) return toast('Already busy...');
                var cfg = collectConfig(true);
                if (cfg.turns.length === 0) return toast('Add at least one message first');

                isBusy = true;
                switchTab('chat');
                try {
                    var s = await ensureHeadlessSession(cfg);
                    var sysKey = [cfg.thinkingLevel, cfg.temperature, cfg.sysTitle, cfg.sysPrompt].join('|');
                    if (activeSessionMeta.sysKey !== sysKey) {
                        setStatus('Config...', 'info');
                        await s.configure({
                            model: cfg.model,
                            thinkingLevel: cfg.thinkingLevel,
                            temperature: cfg.temperature,
                            temporaryChat: cfg.temporaryChat,
                            sysTitle: cfg.sysTitle,
                            sysPrompt: cfg.sysPrompt,
                            headlessTurbo: true
                        });
                        activeSessionMeta.sysKey = sysKey;
                    }

                    // Split trailing user message to send cleanly as the live turn
                    var historyTurns = cfg.turns.slice();
                    var autoPrompt = '';
                    if (historyTurns.length > 0 && historyTurns[historyTurns.length - 1].role === 'user') {
                        autoPrompt = historyTurns.pop().text;
                    }

                    setStatus('Swapping...', 'warn');
                    var swapRes = await s.swapThread({
                        turns: historyTurns,
                        sysPrompt: cfg.sysPrompt,
                        safePacing: cfg.safePacing
                    });
                    if (!swapRes || !swapRes.ok) {
                        throw new Error((swapRes && swapRes.error) ? swapRes.error : 'Swap failed');
                    }

                    chatHistory = historyTurns.slice();
                    renderChat();
                    setStatus('Swapped', 'ok');
                    toast('SIM swapped: ' + historyTurns.length + ' turn(s)');

                    if (autoPrompt) {
                        isBusy = false;
                        await sendChatMessage(autoPrompt);
                        return;
                    }
                } catch(e) {
                    setStatus('Error', 'err');
                    toast('Launch failed: ' + e.message);
                } finally {
                    isBusy = false;
                }
            }

            async function sendChatMessage(textOverride) {
                if (isBusy) return;
                if (!activeSession) return toast('Launch a thread first');
                var text = (textOverride !== undefined ? textOverride : el('chat-input').value).trim();
                if (!text) return;
                if (textOverride === undefined) el('chat-input').value = '';

                isBusy = true;
                setStatus('Streaming', 'info');
                chatHistory.push({ role: 'user', text: text });
                var modelEntry = { role: 'model', text: '', thoughts: '', streaming: true };
                chatHistory.push(modelEntry);
                renderChat();

                try {
                    var res = await activeSession.send({
                        prompt: text,
                        safePacing: !!el('cfg-safe-pacing').checked
                    }, function(prog) {
                        if (prog) {
                            if (prog.thoughts) modelEntry.thoughts = prog.thoughts;
                            if (prog.output) modelEntry.text = prog.output;
                            renderChat();
                        }
                    });
                    modelEntry.streaming = false;
                    modelEntry.thoughts = (res && res.thoughts) || modelEntry.thoughts;
                    modelEntry.text = (res && res.output) || modelEntry.text;
                    renderChat();
                    setStatus('Ready', 'ok');
                } catch(e) {
                    modelEntry.streaming = false;
                    modelEntry.text = '❌ ' + e.message;
                    renderChat();
                    setStatus('Error', 'err');
                } finally {
                    isBusy = false;
                }
            }

            async function launchInVisibleStudio(fromChat) {
                var cfg = collectConfig(true);
                if (fromChat && chatHistory.length > 0) {
                    cfg.turns = chatHistory.filter(function(m) { return m.text && !m.streaming; }).map(function(m) {
                        return { role: m.role, text: m.text };
                    });
                }
                if (cfg.turns.length === 0) return toast('Add at least one turn first');

                // Option 1: if last turn is user, prefill it into the prompt box ready to hit Run!
                var historyTurns = cfg.turns.slice();
                var pendingPrompt = '';
                if (historyTurns.length > 0 && historyTurns[historyTurns.length - 1].role === 'user') {
                    pendingPrompt = historyTurns.pop().text;
                }
                cfg.turns = historyTurns;
                cfg.pendingPrompt = pendingPrompt;

                setStatus('Opening...', 'info');
                try {
                    await window.Omni.studio.openVisibleTab(cfg);
                    setStatus('Opened', 'ok');
                    toast('Opening Studio tab with ' + historyTurns.length + ' turn(s)...');
                } catch(e) {
                    setStatus('Error', 'err');
                    toast('Failed opening tab: ' + e.message);
                }
            }

            el('btn-launch-headless').onclick = launchHeadlessSwap;
            el('btn-launch-visible').onclick = function() { launchInVisibleStudio(false); };
            el('btn-chat-send').onclick = function() { sendChatMessage(); };
            el('btn-chat-swap').onclick = function() { switchTab('builder'); toast('Edit or paste next SIM, then tap Chat Here'); };
            el('btn-chat-open-tab').onclick = function() { launchInVisibleStudio(true); };
            el('btn-chat-export').onclick = function() {
                var cfg = collectConfig(false);
                cfg.turns = chatHistory.filter(function(m) { return m.text && !m.streaming; }).map(function(m) {
                    return { role: m.role, text: m.text };
                });
                el('json-editor').value = JSON.stringify(cfg, null, 2);
                switchTab('json');
                toast('Exported live thread to JSON');
            };
            el('btn-chat-close').onclick = async function() {
                if (activeSession) {
                    try { await activeSession.close(); } catch(_) {}
                    activeSession = null;
                    activeSessionMeta = null;
                }
                chatHistory = [];
                renderChat();
                el('session-badge').innerText = 'No session';
                setStatus('Idle');
                toast('Closed headless session');
            };

            function loadPresets() {
                var user = [];
                try { user = JSON.parse(localStorage.getItem(STORAGE_KEY) || '[]'); } catch(_) {}
                return STARTER_PRESETS.concat(Array.isArray(user) ? user : []);
            }

            function renderPresets() {
                var box = el('presets-list');
                box.innerHTML = '';
                var all = loadPresets();
                all.forEach(function(item, idx) {
                    var count = (item.data && Array.isArray(item.data.turns)) ? item.data.turns.length : 0;
                    var card = document.createElement('div');
                    card.className = 'p-3 rounded-xl bg-[#161B22] border border-[#30363D] flex items-center justify-between gap-2';
                    card.innerHTML =
                        '<div class="min-w-0">' +
                            '<div class="font-bold text-white truncate">' + esc(item.title) + '</div>' +
                            '<div class="text-[10px] text-[#8B949E]">' + count + ' turn(s)' + (item.data && item.data.temporaryChat ? ' • Incognito' : '') + '</div>' +
                        '</div>' +
                        '<div class="flex gap-1.5 shrink-0">' +
                            '<button class="load-btn px-2.5 py-1 rounded-lg bg-[#00E5FF] text-[#0D1117] font-bold">Load</button>' +
                            (idx >= STARTER_PRESETS.length ? '<button class="del-btn px-2 py-1 rounded-lg bg-[#DA3633]/25 text-[#F85149] font-bold">✕</button>' : '') +
                        '</div>';
                    card.querySelector('.load-btn').onclick = function() {
                        applyConfig(item.data || {});
                        switchTab('builder');
                        toast('Loaded ' + item.title);
                    };
                    var del = card.querySelector('.del-btn');
                    if (del) {
                        del.onclick = function() {
                            var user = [];
                            try { user = JSON.parse(localStorage.getItem(STORAGE_KEY) || '[]'); } catch(_) {}
                            user = user.filter(function(x) { return x.id !== item.id; });
                            localStorage.setItem(STORAGE_KEY, JSON.stringify(user));
                            renderPresets();
                        };
                    }
                    box.appendChild(card);
                });
            }

            el('btn-save-preset').onclick = function() {
                var title = el('preset-name').value.trim() || ('SIM Preset ' + new Date().toLocaleTimeString());
                var user = [];
                try { user = JSON.parse(localStorage.getItem(STORAGE_KEY) || '[]'); } catch(_) {}
                user.unshift({ id: 'usr_' + Date.now(), title: title, data: collectConfig(true) });
                localStorage.setItem(STORAGE_KEY, JSON.stringify(user));
                el('preset-name').value = '';
                renderPresets();
                toast('Saved preset: ' + title);
            };

            renderTurns();
            renderPresets();
            refreshProfiles();
        })();
    </script>
</body>
</html>
""".trimIndent()
val DEFAULT_PRESET_FLEET_PLAYBOOK_HTML = """
<!-- omni-preset-fleet-v1 -->
<!DOCTYPE html>
<html lang="en">
<head>
    <meta charset="UTF-8">
    <meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no">
    <title>Preset Fleet Sync</title>
    <style>
        *, *::before, *::after { box-sizing: border-box; }
        html, body { margin: 0; padding: 0; height: 100%; background-color: #0D1117; color: #E8EAED; font-family: ui-sans-serif, system-ui, -apple-system, sans-serif; -webkit-tap-highlight-color: transparent; }
        button, input, textarea { font: inherit; color: inherit; background: transparent; border: 0; margin: 0; padding: 0; }
        button { cursor: pointer; }
        .mono { font-family: ui-monospace, SFMono-Regular, Menlo, Monaco, Consolas, monospace; }
        .hidden { display: none !important; }
        .flex { display: flex; }
        .flex-col { flex-direction: column; }
        .flex-1 { flex: 1 1 0%; min-height: 0; }
        .shrink-0 { flex-shrink: 0; }
        .items-center { align-items: center; }
        .justify-between { justify-content: space-between; }
        .gap-1\.5 { gap: 0.375rem; }
        .gap-2 { gap: 0.5rem; }
        .space-y-2 > * + * { margin-top: 0.5rem; }
        .space-y-3 > * + * { margin-top: 0.75rem; }
        .h-screen { height: 100vh; height: 100dvh; }
        .h-11 { height: 2.75rem; }
        .w-full { width: 100%; }
        .w-2 { width: 0.5rem; }
        .h-2 { height: 0.5rem; }
        .min-w-0 { min-width: 0; }
        .overflow-hidden { overflow: hidden; }
        .overflow-y-auto { overflow-y: auto; }
        .p-2\.5 { padding: 0.625rem; }
        .p-3 { padding: 0.75rem; }
        .px-2 { padding-left: 0.5rem; padding-right: 0.5rem; }
        .px-2\.5 { padding-left: 0.625rem; padding-right: 0.625rem; }
        .px-3 { padding-left: 0.75rem; padding-right: 0.75rem; }
        .py-0\.5 { padding-top: 0.125rem; padding-bottom: 0.125rem; }
        .py-1 { padding-top: 0.25rem; padding-bottom: 0.25rem; }
        .py-1\.5 { padding-top: 0.375rem; padding-bottom: 0.375rem; }
        .py-2 { padding-top: 0.5rem; padding-bottom: 0.5rem; }
        .py-2\.5 { padding-top: 0.625rem; padding-bottom: 0.625rem; }
        .pb-24 { padding-bottom: 6rem; }
        .mb-1 { margin-bottom: 0.25rem; }
        .text-\[10px\] { font-size: 10px; line-height: 14px; }
        .text-\[11px\] { font-size: 11px; line-height: 15px; }
        .text-xs { font-size: 0.75rem; line-height: 1rem; }
        .text-sm { font-size: 0.875rem; line-height: 1.25rem; }
        .font-bold { font-weight: 700; }
        .font-semibold { font-weight: 600; }
        .uppercase { text-transform: uppercase; }
        .truncate { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
        .whitespace-pre-wrap { white-space: pre-wrap; }
        .outline-none { outline: none; }
        .resize-y { resize: vertical; }
        .border { border: 1px solid #30363D; }
        .border-b { border-bottom: 1px solid #30363D; }
        .border-t { border-top: 1px solid #30363D; }
        .rounded-lg { border-radius: 0.5rem; }
        .rounded-xl { border-radius: 0.75rem; }
        .rounded-full { border-radius: 9999px; }
        .fixed { position: fixed; }
        .bottom-0 { bottom: 0; }
        .left-0 { left: 0; }
        .right-0 { right: 0; }
        .bg-\[\#010409\] { background-color: #010409; }
        .bg-\[\#0D1117\] { background-color: #0D1117; }
        .bg-\[\#161B22\] { background-color: #161B22; }
        .bg-\[\#21262D\] { background-color: #21262D; }
        .bg-\[\#00E5FF\] { background-color: #00E5FF; }
        .bg-\[\#00E5FF\]\/15 { background-color: rgba(0,229,255,0.15); }
        .bg-\[\#1F6FEB\]\/20 { background-color: rgba(31,111,235,0.2); }
        .bg-\[\#238636\]\/20 { background-color: rgba(35,134,54,0.2); }
        .bg-\[\#D29922\]\/20 { background-color: rgba(210,153,34,0.2); }
        .bg-\[\#DA3633\] { background-color: #DA3633; }
        .bg-\[\#DA3633\]\/20 { background-color: rgba(218,54,51,0.2); }
        .bg-\[\#3FB950\] { background-color: #3FB950; }
        .bg-\[\#E3B341\] { background-color: #E3B341; }
        .bg-\[\#F85149\] { background-color: #F85149; }
        .text-white { color: #FFFFFF; }
        .text-\[\#0D1117\] { color: #0D1117; }
        .text-\[\#00E5FF\] { color: #00E5FF; }
        .text-\[\#8AB4F8\] { color: #8AB4F8; }
        .text-\[\#58A6FF\] { color: #58A6FF; }
        .text-\[\#3FB950\] { color: #3FB950; }
        .text-\[\#E3B341\] { color: #E3B341; }
        .text-\[\#F85149\] { color: #F85149; }
        .text-\[\#E8EAED\] { color: #E8EAED; }
        .text-\[\#C9D1D9\] { color: #C9D1D9; }
        .text-\[\#8B949E\] { color: #8B949E; }
        .border-\[\#00E5FF\] { border-color: #00E5FF; }
        .border-\[\#30363D\] { border-color: #30363D; }
        .border-\[\#3FB950\]\/50 { border-color: rgba(63,185,80,0.5); }
        .border-\[\#E3B341\]\/50 { border-color: rgba(227,179,65,0.5); }
        .border-\[\#F85149\]\/50 { border-color: rgba(248,81,73,0.5); }
        .border-\[\#58A6FF\]\/50 { border-color: rgba(88,166,255,0.5); }
        .accent-\[\#00E5FF\] { accent-color: #00E5FF; }
        .active\:scale-95:active { transform: scale(0.95); }
        .transition { transition: all 150ms ease; }
    </style>
</head>
<body class="flex flex-col h-screen overflow-hidden text-xs">
    <header class="flex items-center justify-between px-3 h-11 bg-[#161B22] border-b border-[#30363D] shrink-0">
        <div class="flex items-center gap-2 min-w-0">
            <span class="text-sm">🎛️</span>
            <span class="font-bold text-sm text-[#00E5FF] truncate">Preset Fleet Sync</span>
        </div>
        <span id="status-pill" class="px-2 py-0.5 text-[10px] font-bold rounded-full bg-[#21262D] text-[#8B949E] border border-[#30363D] shrink-0">Idle</span>
    </header>

    <main class="flex-1 overflow-y-auto p-3 pb-24 space-y-3">
        <!-- Mode Toggle -->
        <div class="bg-[#161B22] border border-[#30363D] rounded-xl p-1 flex gap-1 font-bold">
            <button id="btn-mode-replace" class="flex-1 py-2 rounded-lg bg-[#00E5FF]/15 text-[#00E5FF] border border-[#00E5FF]">✏️ Replace Existing</button>
            <button id="btn-mode-create" class="flex-1 py-2 rounded-lg text-[#8B949E] border border-transparent">✨ Create New</button>
        </div>

        <!-- Preset Fields -->
        <div class="bg-[#161B22] border border-[#30363D] rounded-xl p-3 space-y-2.5">
            <div>
                <label id="lbl-title" class="block text-[10px] font-bold uppercase text-[#8AB4F8] mb-1">Target Preset Title to Replace</label>
                <input id="input-title" type="text" placeholder="e.g. Exam Solver" class="w-full px-2.5 py-2 rounded-lg bg-[#0D1117] border border-[#30363D] text-xs font-semibold outline-none" />
            </div>

            <div>
                <div class="flex items-center justify-between mb-1">
                    <label id="lbl-body" class="text-[10px] font-bold uppercase text-[#8AB4F8]">Replacement System Instruction</label>
                    <div class="flex items-center gap-1.5">
                        <span id="body-chars" class="text-[10px] text-[#8B949E] mono">0c</span>
                        <button id="btn-paste-body" class="px-2 py-0.5 rounded bg-[#21262D] text-[#00E5FF] font-bold">📋 Paste</button>
                        <button id="btn-copy-body" class="px-2 py-0.5 rounded bg-[#21262D] text-[#8AB4F8] font-semibold">📄 Copy</button>
                        <button id="btn-clear-body" class="px-2 py-0.5 rounded bg-[#21262D] text-[#F85149] font-semibold">Clear</button>
                    </div>
                </div>
                <textarea id="input-body" rows="6" placeholder="Paste or type the system instruction..." class="w-full px-2.5 py-2 rounded-lg bg-[#0D1117] border border-[#30363D] text-xs mono outline-none resize-y"></textarea>
            </div>

            <div class="flex flex-wrap items-center justify-between gap-2 pt-1 border-t border-[#30363D]">
                <label id="wrap-create-if-missing" class="flex items-center gap-2 cursor-pointer">
                    <input id="chk-create-if-missing" type="checkbox" checked class="accent-[#00E5FF]" />
                    <span class="font-semibold text-[#C9D1D9]">Create if title is missing</span>
                </label>
                <label id="wrap-skip-if-exists" class="hidden flex items-center gap-2 cursor-pointer">
                    <input id="chk-skip-if-exists" type="checkbox" checked class="accent-[#00E5FF]" />
                    <span class="font-semibold text-[#C9D1D9]">Skip if title already exists</span>
                </label>
                <div class="flex items-center gap-1.5">
                    <span class="text-[11px] text-[#8B949E]">Workers:</span>
                    <button id="btn-conc-minus" class="px-2 py-0.5 rounded bg-[#21262D] font-bold">-</button>
                    <span id="lbl-conc" class="font-bold text-[#00E5FF] mono">1</span>
                    <button id="btn-conc-plus" class="px-2 py-0.5 rounded bg-[#21262D] font-bold">+</button>
                </div>
            </div>
        </div>

        <!-- Profiles List -->
        <div class="bg-[#161B22] border border-[#30363D] rounded-xl p-3 space-y-2">
            <div class="flex flex-wrap items-center justify-between gap-2">
                <span class="font-bold text-[#E8EAED]">Target Profiles (<span id="selected-count">0</span>)</span>
                <div class="flex items-center gap-1.5">
                    <button id="btn-sel-verified" class="px-2 py-1 rounded bg-[#21262D] text-[#3FB950] font-bold text-[10px]">All Verified</button>
                    <button id="btn-sel-none" class="px-2 py-1 rounded bg-[#21262D] text-[#8B949E] font-semibold text-[10px]">None</button>
                    <button id="btn-refresh-prof" class="px-2 py-1 rounded bg-[#21262D] text-[#00E5FF] font-bold text-[10px]">↻ Refresh</button>
                </div>
            </div>
            <div id="profiles-box" class="space-y-1.5"></div>
        </div>

        <!-- Live Audit Log -->
        <div class="bg-[#161B22] border border-[#30363D] rounded-xl p-3 space-y-1.5">
            <div class="flex items-center justify-between">
                <span class="text-[10px] font-bold uppercase text-[#8B949E]">Run Log</span>
                <button id="btn-clear-log" class="text-[10px] text-[#8B949E]">Clear</button>
            </div>
            <pre id="log-box" class="w-full bg-[#010409] border border-[#30363D] rounded-lg p-2.5 mono text-[10px] text-[#3FB950] whitespace-pre-wrap overflow-y-auto" style="max-height:180px;">Ready. Enter title & instruction, then tap Run.</pre>
        </div>
    </main>

    <div class="fixed bottom-0 left-0 right-0 flex gap-2 p-2.5 bg-[#161B22] border-t border-[#30363D]">
        <button id="btn-run" class="flex-1 py-2.5 rounded-xl bg-[#00E5FF] text-[#0D1117] font-bold text-xs active:scale-95 transition">🚀 Sync Presets Across Fleet</button>
        <button id="btn-stop" class="hidden flex-1 py-2.5 rounded-xl bg-[#DA3633] text-white font-bold text-xs active:scale-95 transition">🛑 Emergency Stop</button>
    </div>

    <script>
        (function() {
            var STORE_KEY = 'omni_preset_fleet_draft_v1';
            var mode = 'replace';
            var concurrency = 1;
            var profiles = [];
            var selectedIds = {};
            var profileState = {};
            var isRunning = false;
            var isAborted = false;

            function el(id) { return document.getElementById(id); }

            function setStatus(txt, tone) {
                var p = el('status-pill');
                p.innerText = txt;
                var cls = 'bg-[#21262D] text-[#8B949E] border-[#30363D]';
                if (tone === 'ok') cls = 'bg-[#238636]/20 text-[#3FB950] border-[#3FB950]/50';
                else if (tone === 'warn') cls = 'bg-[#D29922]/20 text-[#E3B341] border-[#E3B341]/50';
                else if (tone === 'err') cls = 'bg-[#DA3633]/20 text-[#F85149] border-[#F85149]/50';
                else if (tone === 'info') cls = 'bg-[#1F6FEB]/20 text-[#58A6FF] border-[#58A6FF]/50';
                p.className = 'px-2 py-0.5 text-[10px] font-bold rounded-full border shrink-0 ' + cls;
            }

            function appendLog(msg) {
                var box = el('log-box');
                var t = new Date().toLocaleTimeString();
                box.textContent += '\n[' + t + '] ' + msg;
                box.scrollTop = box.scrollHeight;
            }

            function toast(msg) {
                try { if (window.Omni && Omni.toast) Omni.toast(String(msg)); } catch(_) {}
            }

            function saveDraft() {
                try {
                    localStorage.setItem(STORE_KEY, JSON.stringify({
                        mode: mode,
                        concurrency: concurrency,
                        title: el('input-title').value,
                        body: el('input-body').value,
                        createIfMissing: !!el('chk-create-if-missing').checked,
                        skipIfExists: !!el('chk-skip-if-exists').checked
                    }));
                } catch(_) {}
            }

            function loadDraft() {
                try {
                    var raw = localStorage.getItem(STORE_KEY);
                    if (!raw) return;
                    var d = JSON.parse(raw);
                    if (d.mode === 'create' || d.mode === 'replace') mode = d.mode;
                    if (d.concurrency) concurrency = Math.max(1, Math.min(4, parseInt(d.concurrency, 10) || 1));
                    if (typeof d.title === 'string') el('input-title').value = d.title;
                    if (typeof d.body === 'string') el('input-body').value = d.body;
                    if (typeof d.createIfMissing === 'boolean') el('chk-create-if-missing').checked = d.createIfMissing;
                    if (typeof d.skipIfExists === 'boolean') el('chk-skip-if-exists').checked = d.skipIfExists;
                } catch(_) {}
            }

            function updateModeUI() {
                var isRep = mode === 'replace';
                el('btn-mode-replace').className = 'flex-1 py-2 rounded-lg border ' + (isRep ? 'bg-[#00E5FF]/15 text-[#00E5FF] border-[#00E5FF]' : 'text-[#8B949E] border-transparent');
                el('btn-mode-create').className = 'flex-1 py-2 rounded-lg border ' + (!isRep ? 'bg-[#00E5FF]/15 text-[#00E5FF] border-[#00E5FF]' : 'text-[#8B949E] border-transparent');
                el('lbl-title').innerText = isRep ? 'Target Preset Title to Replace' : 'New Preset Title';
                el('lbl-body').innerText = isRep ? 'Replacement System Instruction' : 'New System Instruction';
                el('wrap-create-if-missing').classList.toggle('hidden', !isRep);
                el('wrap-skip-if-exists').classList.toggle('hidden', isRep);
                el('lbl-conc').innerText = String(concurrency);
                el('body-chars').innerText = el('input-body').value.length + 'c';
            }

            function renderProfiles() {
                var box = el('profiles-box');
                box.innerHTML = '';
                var count = 0;
                profiles.forEach(function(p) {
                    var locked = !!p.needsVerification;
                    var checked = !!selectedIds[p.id];
                    if (checked) count++;

                    var row = document.createElement('div');
                    row.className = 'flex items-center justify-between gap-2 px-2.5 py-2 rounded-lg bg-[#0D1117] border border-[#30363D]';

                    var left = document.createElement('label');
                    left.className = 'flex items-center gap-2 min-w-0 flex-1';
                    var cb = document.createElement('input');
                    cb.type = 'checkbox';
                    cb.checked = checked;
                    cb.disabled = isRunning || locked;
                    cb.className = 'accent-[#00E5FF]';
                    cb.onchange = function() {
                        selectedIds[p.id] = cb.checked;
                        renderProfiles();
                    };

                    var dot = document.createElement('span');
                    dot.className = 'w-2 h-2 rounded-full shrink-0 ' + (locked ? 'bg-[#F85149]' : (p.isQuotaExhausted ? 'bg-[#E3B341]' : 'bg-[#3FB950]'));

                    var nameSpan = document.createElement('span');
                    nameSpan.className = 'font-semibold truncate ' + (locked ? 'text-[#8B949E]' : 'text-[#E8EAED]');
                    nameSpan.textContent = p.name || p.id;

                    left.appendChild(cb);
                    left.appendChild(dot);
                    left.appendChild(nameSpan);

                    var st = profileState[p.id] || (locked ? { text: 'Verify Lock', color: 'text-[#F85149]' } : (p.isQuotaExhausted ? { text: 'Quota (OK)', color: 'text-[#E3B341]' } : { text: 'Ready', color: 'text-[#8B949E]' }));
                    var stSpan = document.createElement('span');
                    stSpan.className = 'text-[10px] font-bold shrink-0 ' + st.color;
                    stSpan.textContent = st.text;

                    row.appendChild(left);
                    row.appendChild(stSpan);
                    box.appendChild(row);
                });
                el('selected-count').innerText = String(count);
            }

            async function loadProfiles(keepSelection) {
                if (!window.Omni || !Omni.profiles) return;
                try {
                    var list = await Omni.profiles.list();
                    profiles = Array.isArray(list) ? list : [];
                    if (!keepSelection) {
                        selectedIds = {};
                        profiles.forEach(function(p) {
                            selectedIds[p.id] = !p.needsVerification;
                        });
                    }
                    renderProfiles();
                } catch(e) {
                    appendLog('Failed loading profiles: ' + e.message);
                }
            }

            el('btn-mode-replace').onclick = function() { mode = 'replace'; updateModeUI(); saveDraft(); };
            el('btn-mode-create').onclick = function() { mode = 'create'; updateModeUI(); saveDraft(); };
            el('input-title').oninput = saveDraft;
            el('input-body').oninput = function() { el('body-chars').innerText = this.value.length + 'c'; saveDraft(); };
            el('chk-create-if-missing').onchange = saveDraft;
            el('chk-skip-if-exists').onchange = saveDraft;

            el('btn-conc-minus').onclick = function() { if (concurrency > 1) { concurrency--; updateModeUI(); saveDraft(); } };
            el('btn-conc-plus').onclick = function() { if (concurrency < 4) { concurrency++; updateModeUI(); saveDraft(); } };

            el('btn-paste-body').onclick = function() {
                var clip = window.Omni ? Omni.getClipboard() : '';
                if (!clip) return toast('Clipboard is empty');
                el('input-body').value = clip;
                updateModeUI();
                saveDraft();
                toast('Pasted ' + clip.length + ' chars');
            };
            el('btn-copy-body').onclick = function() {
                if (window.Omni) Omni.copy(el('input-body').value);
                toast('Copied instruction');
            };
            el('btn-clear-body').onclick = function() {
                el('input-body').value = '';
                updateModeUI();
                saveDraft();
            };
            el('btn-clear-log').onclick = function() { el('log-box').textContent = 'Log cleared.'; };

            el('btn-sel-verified').onclick = function() {
                profiles.forEach(function(p) { selectedIds[p.id] = !p.needsVerification; });
                renderProfiles();
            };
            el('btn-sel-none').onclick = function() {
                profiles.forEach(function(p) { selectedIds[p.id] = false; });
                renderProfiles();
            };
            el('btn-refresh-prof').onclick = function() { loadProfiles(false); toast('Refreshed profiles'); };

            el('btn-run').onclick = async function() {
                if (isRunning) return;
                var title = el('input-title').value.trim();
                var body = el('input-body').value.trim();
                if (!title) return toast('Enter a preset title first!');
                if (!body) return toast('Enter the system instruction text!');

                var targets = profiles.filter(function(p) { return selectedIds[p.id] && !p.needsVerification; });
                if (targets.length === 0) return toast('Select at least one verified profile!');

                saveDraft();
                isRunning = true;
                isAborted = false;
                profileState = {};
                targets.forEach(function(p) { profileState[p.id] = { text: 'Queued', color: 'text-[#8B949E]' }; });
                renderProfiles();

                el('btn-run').classList.add('hidden');
                el('btn-stop').classList.remove('hidden');
                setStatus('Syncing 0/' + targets.length, 'info');
                el('log-box').textContent = 'Starting ' + mode.toUpperCase() + ' for "' + title + '" across ' + targets.length + ' profile(s)...';

                try { if (Omni.wakeLock) await Omni.wakeLock.acquire('PresetFleetSync'); } catch(_) {}
                try { if (Omni.screen) await Omni.screen.keepAwake(true); } catch(_) {}

                var queue = targets.slice();
                var done = 0;
                var okCount = 0;
                var skipCount = 0;
                var errCount = 0;
                var createIfMissing = !!el('chk-create-if-missing').checked;
                var skipIfExists = !!el('chk-skip-if-exists').checked;

                async function worker() {
                    while (queue.length > 0 && !isAborted) {
                        var prof = queue.shift();
                        if (!prof) break;
                        var sess = null;
                        profileState[prof.id] = { text: 'Booting...', color: 'text-[#58A6FF]' };
                        renderProfiles();
                        appendLog('[' + prof.name + '] Booting AI Studio session...');

                        try {
                            sess = await Omni.studio.createSession({
                                profile: prof.id,
                                temporaryChat: true,
                                allowQuotaFallback: true
                            });
                            if (isAborted) throw new Error('Aborted by user');

                            profileState[prof.id] = { text: 'Saving preset...', color: 'text-[#E3B341]' };
                            renderProfiles();

                            var outcome = await sess.configure({
                                sysTitle: title,
                                sysPrompt: body,
                                temporaryChat: true,
                                headlessTurbo: true,
                                presetAction: mode,
                                createIfMissing: createIfMissing,
                                skipIfExists: skipIfExists,
                                forceUpdateSysPrompt: true
                            });
                            var outStr = String(outcome || 'Configured');
                            if (outStr.indexOf('Skipped') !== -1) {
                                skipCount++;
                                profileState[prof.id] = { text: '⏭️ ' + outStr, color: 'text-[#E3B341]' };
                                appendLog('[' + prof.name + '] ⏭️ ' + outStr);
                            } else {
                                okCount++;
                                profileState[prof.id] = { text: '✅ ' + outStr, color: 'text-[#3FB950]' };
                                appendLog('[' + prof.name + '] ✅ ' + outStr + ' "' + title + '"');
                            }
                        } catch(e) {
                            errCount++;
                            var msg = e && e.message ? e.message : String(e);
                            profileState[prof.id] = { text: '❌ Failed', color: 'text-[#F85149]' };
                            appendLog('[' + prof.name + '] ❌ ' + msg);
                        } finally {
                            if (sess) { try { await sess.close(); } catch(_) {} }
                            done++;
                            setStatus('Syncing ' + done + '/' + targets.length, 'info');
                            renderProfiles();
                        }
                    }
                }

                try {
                    var workers = [];
                    var slots = Math.min(concurrency, targets.length);
                    for (var i = 0; i < slots; i++) workers.push(worker());
                    await Promise.all(workers);

                    if (isAborted) {
                        setStatus('Stopped', 'err');
                        appendLog('🛑 Stopped by user.');
                    } else {
                        setStatus('Done (' + okCount + ' ok)', errCount > 0 ? 'warn' : 'ok');
                        appendLog('🏁 Finished! Saved: ' + okCount + ' | Skipped: ' + skipCount + ' | Errors: ' + errCount);
                        toast('Synced ' + okCount + '/' + targets.length + ' profiles!');
                    }
                } finally {
                    try { if (Omni.screen) await Omni.screen.keepAwake(false); } catch(_) {}
                    try { if (Omni.wakeLock) await Omni.wakeLock.release(); } catch(_) {}
                    isRunning = false;
                    el('btn-run').classList.remove('hidden');
                    el('btn-stop').classList.add('hidden');
                    renderProfiles();
                }
            };

            el('btn-stop').onclick = function() {
                isAborted = true;
                try { Omni.studio.abort(); } catch(_) {}
                setStatus('Stopping...', 'err');
                appendLog('🛑 Emergency stop triggered...');
            };

            loadDraft();
            updateModeUI();
            loadProfiles(false);
        })();
    </script>
</body>
</html>
""".trimIndent()
val DEFAULT_STARTER_PLAYBOOK_HTML = """
<!DOCTYPE html>
<html lang="en">
<head>
    <meta charset="UTF-8">
    <meta name="viewport" content="width=device-width, initial-scale=1.0">
    <title>Omni Autonomous Playbook</title>
    <style>
        *, *::before, *::after { box-sizing: border-box; }
        html, body { margin: 0; padding: 0; background-color: #0D1117; color: #E8EAED; font-family: ui-sans-serif, system-ui, -apple-system, sans-serif; -webkit-tap-highlight-color: transparent; }
        button, textarea { font: inherit; color: inherit; background: transparent; border: 0; margin: 0; padding: 0; }
        button { cursor: pointer; }
        h1, p, pre { margin: 0; }
        .p-4 { padding: 1rem; }
        .p-3 { padding: 0.75rem; }
        .p-2\.5 { padding: 0.625rem; }
        .px-2\.5 { padding-left: 0.625rem; padding-right: 0.625rem; }
        .py-1 { padding-top: 0.25rem; padding-bottom: 0.25rem; }
        .pb-3 { padding-bottom: 0.75rem; }
        .max-w-2xl { max-width: 42rem; }
        .mx-auto { margin-left: auto; margin-right: auto; }
        .space-y-4 > * + * { margin-top: 1rem; }
        .space-y-1\.5 > * + * { margin-top: 0.375rem; }
        .flex { display: flex; }
        .grid { display: grid; }
        .grid-cols-2 { grid-template-columns: repeat(2, minmax(0, 1fr)); }
        .gap-2 { gap: 0.5rem; }
        .items-center { align-items: center; }
        .justify-between { justify-content: space-between; }
        .w-full { width: 100%; }
        .h-64 { height: 16rem; }
        .border { border: 1px solid #30363D; }
        .border-b { border-bottom: 1px solid #1F2937; }
        .border-gray-800 { border-color: #1F2937; }
        .border-gray-700 { border-color: #374151; }
        .border-sky-700 { border-color: #0369A1; }
        .border-amber-700 { border-color: #B45309; }
        .border-emerald-700 { border-color: #047857; }
        .border-rose-700 { border-color: #BE123C; }
        .border-purple-700 { border-color: #7E22CE; }
        .rounded-lg { border-radius: 0.5rem; }
        .rounded-full { border-radius: 9999px; }
        .text-xl { font-size: 1.25rem; line-height: 1.75rem; }
        .text-sm { font-size: 0.875rem; line-height: 1.25rem; }
        .text-xs { font-size: 0.75rem; line-height: 1rem; }
        .font-bold { font-weight: 700; }
        .font-semibold { font-weight: 600; }
        .font-medium { font-weight: 500; }
        .font-mono { font-family: ui-monospace, SFMono-Regular, Menlo, Monaco, Consolas, monospace; }
        .uppercase { text-transform: uppercase; }
        .tracking-wider { letter-spacing: 0.05em; }
        .text-left { text-align: left; }
        .overflow-y-auto { overflow-y: auto; }
        .whitespace-pre-wrap { white-space: pre-wrap; }
        .outline-none { outline: none; }
        .bg-\[\#161B22\] { background-color: #161B22; }
        .bg-black\/60 { background-color: rgba(0,0,0,0.6); }
        .bg-gray-800 { background-color: #1F2937; }
        .bg-sky-600 { background-color: #0284C7; }
        .bg-sky-900 { background-color: #0C4A6E; }
        .bg-amber-900 { background-color: #78350F; }
        .bg-emerald-900 { background-color: #064E3B; }
        .bg-rose-900 { background-color: #881337; }
        .bg-purple-900 { background-color: #581C87; }
        .text-white { color: #FFFFFF; }
        .text-gray-300 { color: #D1D5DB; }
        .text-gray-400 { color: #9CA3AF; }
        .text-gray-500 { color: #6B7280; }
        .text-sky-300 { color: #7DD3FC; }
        .text-sky-400 { color: #38BDF8; }
        .text-amber-300 { color: #FCD34D; }
        .text-emerald-300 { color: #6EE7B7; }
        .text-emerald-400 { color: #34D399; }
        .text-rose-300 { color: #FDA4AF; }
        .text-rose-400 { color: #FB7185; }
        .text-purple-300 { color: #D8B4FE; }
        .text-green-400 { color: #4ADE80; }
        .text-yellow-300 { color: #FDE047; }
        .hover\:bg-gray-700:hover { background-color: #374151; }
        .hover\:bg-sky-500:hover { background-color: #0EA5E9; }
        .hover\:text-gray-300:hover { color: #D1D5DB; }
        .focus\:border-sky-500:focus { border-color: #0EA5E9; }
    </style>
</head>
<body class="p-4 max-w-2xl mx-auto space-y-4">
    <div class="flex items-center justify-between border-b border-gray-800 pb-3">
        <div>
            <h1 class="text-xl font-bold text-sky-400 flex items-center gap-2">
                <span>🧪</span> Omni Studio Agent
            </h1>
            <p class="text-xs text-gray-400">Google AI Studio Puppet + Nexus Python + Conduit IDE</p>
        </div>
        <span id="status-badge" class="px-2.5 py-1 text-xs font-semibold rounded-full bg-gray-800 text-gray-300 border border-gray-700">
            Idle
        </span>
    </div>

    <!-- Quick Action Deck -->
    <div class="grid grid-cols-2 gap-2 text-xs">
        <button id="btn-studio-init" class="bg-gray-800 hover:bg-gray-700 border border-gray-700 p-2.5 rounded-lg font-medium text-left">
            🧠 1. Connect AI Studio
        </button>
        <button id="btn-python-test" class="bg-gray-800 hover:bg-gray-700 border border-gray-700 p-2.5 rounded-lg font-medium text-left">
            🐍 2. Run Python on Nexus
        </button>
        <button id="btn-ide-pull" class="bg-gray-800 hover:bg-gray-700 border border-gray-700 p-2.5 rounded-lg font-medium text-left">
            📂 3. Pull Conduit Project Files
        </button>
        <button id="btn-full-chain" class="bg-sky-600 hover:bg-sky-500 text-white p-2.5 rounded-lg font-bold text-left">
            ⚡ 4. Run Full Autonomous Chain
        </button>
    </div>

    <!-- Prompt Box -->
    <div class="space-y-1.5">
        <label class="text-xs font-semibold text-gray-400 uppercase tracking-wider">Prompt Instruction</label>
        <textarea id="prompt-input" rows="3" class="w-full bg-[#161B22] border border-gray-700 rounded-lg p-3 text-sm focus:border-sky-500 outline-none" placeholder="Type prompt for AI Studio puppet..."></textarea>
    </div>

    <!-- Execution Log Terminal -->
    <div class="space-y-1.5">
        <div class="flex items-center justify-between">
            <label class="text-xs font-semibold text-gray-400 uppercase tracking-wider">Live Execution Stream</label>
            <button id="btn-clear-log" class="text-xs text-gray-500 hover:text-gray-300">Clear</button>
        </div>
        <pre id="log-console" class="w-full h-64 bg-black/60 border border-gray-800 rounded-lg p-3 text-xs font-mono text-green-400 overflow-y-auto whitespace-pre-wrap">Waiting for commands...</pre>
    </div>

    <script>
        const logEl = document.getElementById('log-console');
        const statusBadge = document.getElementById('status-badge');
        function log(msg, color) {
            color = color || 'text-green-400';
            var time = new Date().toLocaleTimeString();
            logEl.innerHTML += '<div class="' + color + '">[' + time + '] ' + msg + '</div>';
            logEl.scrollTop = logEl.scrollHeight;
        }
        function setStatus(text, color) {
            color = color || 'bg-sky-900 text-sky-300 border-sky-700';
            statusBadge.className = 'px-2.5 py-1 text-xs font-semibold rounded-full border ' + color;
            statusBadge.innerText = text;
        }

        document.getElementById('btn-clear-log').onclick = function() { logEl.innerHTML = ''; };

        // 1. Connect AI Studio
        document.getElementById('btn-studio-init').onclick = async function() {
            try {
                setStatus('Connecting Studio...', 'bg-amber-900 text-amber-300 border-amber-700');
                log("🚀 Initializing AI Studio headless puppet session...");
                await Omni.studio.init('default');
                log("⚙️ Configuring Thinking Level to High and setting prompt preset...");
                await Omni.studio.configure({
                    thinkingLevel: "High",
                    temporaryChat: true,
                    sysTitle: "Omni Agent",
                    sysPrompt: "You are an autonomous engineering assistant connected to Nexus Python and Conduit IDE."
                });
                setStatus('Studio Ready', 'bg-emerald-900 text-emerald-300 border-emerald-700');
                log("✅ AI Studio Puppet is fully armed and ready!", "text-emerald-400");
                Omni.toast("AI Studio Puppet Ready!");
            } catch(e) {
                setStatus('Error', 'bg-rose-900 text-rose-300 border-rose-700');
                log("❌ Studio Error: " + e.message, "text-rose-400");
            }
        };

        // 2. Run Python on Nexus
        document.getElementById('btn-python-test').onclick = async function() {
            try {
                setStatus('Python Running...', 'bg-amber-900 text-amber-300 border-amber-700');
                log("🐍 Dispatching Python script to Nexus microkernel...");
                const code = 'import sys, platform\n' +
                             'print("Python " + platform.python_version() + " active on Nexus!")\n' +
                             'print("Platform: " + sys.platform)\n' +
                             'for i in range(1, 4):\n' +
                             '    print("Counting tick " + str(i) + " from background process...")\n';

                const output = await Omni.python.run(code, function(chunk) {
                    log(chunk.trim(), "text-yellow-300");
                });
                setStatus('Python Done', 'bg-emerald-900 text-emerald-300 border-emerald-700');
                log("🏁 Output:\n" + output, "text-emerald-300");
            } catch(e) {
                setStatus('Error', 'bg-rose-900 text-rose-300 border-rose-700');
                log("❌ Python Error: " + e.message, "text-rose-400");
            }
        };

        // 3. Pull Conduit Project Files
        document.getElementById('btn-ide-pull').onclick = async function() {
            try {
                setStatus('Pulling Files...', 'bg-amber-900 text-amber-300 border-amber-700');
                log("📂 Requesting project files from Conduit IDE...");
                const files = await Omni.ide.pullFiles("Omni", ["README.md", "build.gradle"]);
                setStatus('Files Pulled', 'bg-emerald-900 text-emerald-300 border-emerald-700');
                log("✅ Pulled " + files.length + " file(s) from Conduit IDE!", "text-emerald-400");
                files.forEach(function(f) {
                    var len = f.content ? f.content.length : 0;
                    log("📄 " + f.path + " (" + len + " chars)");
                });
            } catch(e) {
                setStatus('Error', 'bg-rose-900 text-rose-300 border-rose-700');
                log("❌ Pull Error: " + e.message, "text-rose-400");
            }
        };

        // 4. Full Autonomous Chain
        document.getElementById('btn-full-chain').onclick = async function() {
            try {
                setStatus('Executing Chain...', 'bg-purple-900 text-purple-300 border-purple-700');
                log("⚡ Starting Autonomous Pipeline...", "text-purple-300");

                log("1️⃣ Ensuring Studio session...");
                await Omni.studio.init('default');

                const prompt = document.getElementById('prompt-input').value.trim() || 
                    "Analyze this project structure and suggest an optimization.";

                log('2️⃣ Sending prompt to AI Studio: "' + prompt + '"');
                const turn = await Omni.studio.send({ prompt: prompt }, function(progress) {
                    if (progress && progress.thoughts) log("🧠 " + progress.thoughts.slice(-120), "text-gray-400");
                });

                log("🎉 AI Studio Responded:\n" + turn.output, "text-sky-300");
                setStatus('Chain Complete', 'bg-emerald-900 text-emerald-300 border-emerald-700');
                Omni.toast("Autonomous Chain Finished!");
            } catch(e) {
                setStatus('Error', 'bg-rose-900 text-rose-300 border-rose-700');
                log("💥 Chain Error: " + e.message, "text-rose-400");
            }
        };
    </script>
</body>
</html>
""".trimIndent()