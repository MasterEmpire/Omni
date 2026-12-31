package com.omni.plugin.browser.models

private const val SHARED_OMNI_RUNTIME_SPEC = """
SHARED RUNTIME & WINDOW.OMNI APIS (PLAYBOOKS)
- Runtime Environment:
  Single-file HTML/JS applet served at http://localhost:<port>/playbooks/<id>.html with window.Omni pre-injected at document-start.
  For offline reliability, prefer inline CSS/JS over external CDNs.

1. PROFILES & HEALTH
- Omni.profiles.list() -> Promise<Array<ProfileInfo>>
  ProfileInfo:
    id: string
    name: string
    color: string ("#RRGGBB")
    promptsSentToday: number
    totalPromptsLifetime: number
    lastQuotaHitTimestamp: number (ms)
    lastTextQuotaHitTimestamp: number (ms)
    lastImageQuotaHitTimestamp: number (ms)
    isQuotaExhausted: boolean (active text quota flag since last PT midnight)
    isTextQuotaExhausted: boolean
    isImageQuotaExhausted: boolean
    needsVerification: boolean
    verificationRequiredAt: number (ms)
    verificationReason: string
    isAvailable: boolean (!isTextQuotaExhausted && !needsVerification)
    isTextAvailable: boolean
    isImageAvailable: boolean
  Profile Selector Aliases (accepted in profile / profileId):
    "default", exact profile id, exact profile display name (case-insensitive), or "random" (auto-picks verified & non-quota-exhausted profile).

2. NEXUS PYTHON EXECUTION
- Omni.python.run(code: string, onProgress?: (chunk: string) => void, onInput?: (prompt: string, provide: (value: string) => void) => void) -> Promise<string>
  - Streams stdout/stderr chunks to onProgress.
  - Invokes onInput whenever Python calls input(prompt); call provide(val) to resume stdin.
- Omni.python.provideInput(callId: string, value: string) -> void

3. CONDUIT IDE INTEROP
- Omni.ide.pullFiles(project: string, files: string[]) -> Promise<Array<{ path: string, content: string }>>
- Omni.ide.commitCxp(xml: string) -> Promise<{ status: string, details: string }>

4. FILESYSTEM
- Relative paths resolve inside plugin data directory; absolute paths (e.g. "/storage/emulated/0/...") access device storage directly.
- Omni.fs.read(path: string) -> Promise<string>
- Omni.fs.write(path: string, content: string) -> Promise<string> (returns absolute file path)
- Omni.fs.list(path: string) -> Promise<string[]>

5. POWER, WAKELOCK, SCREEN & OVERLAY
- Omni.wakeLock.acquire(tag?: string) -> Promise<"Acquired">
  Acquires CPU WakeLock, starts foreground service, and keeps active Playbook WebView running when app is backgrounded.
- Omni.wakeLock.release() -> Promise<"Released">
  Releases WakeLock, foreground service, night dimmer, and keepAwake anchor.
- Omni.screen.keepAwake(enabled: boolean) -> Promise<{ keepAwake: boolean, overlayActive: boolean }>
- Omni.screen.setNightDimmer(enabled: boolean, statusText?: string) -> Promise<{ enabled: boolean, overlayMode: boolean }>
  Displays full-screen OLED black overlay and dims brightness; double-tap wakes screen.
- Omni.screen.updateNightDimmer(statusText: string) -> void
- Omni.overlay.canDraw() -> boolean
- Omni.overlay.request() -> void

6. BROWSER & UI UTILITIES
- Omni.browser.openTab(url: string, profileId?: string) -> boolean
- Omni.toast(msg: string) -> void
- Omni.vibrate(ms?: number) -> void (default 50ms)
- Omni.copy(text: string) -> void
- Omni.getClipboard() -> string

7. GENERAL HEADLESS WEB AGENT (Omni.webAgent)
- Omni.webAgent.createSession(opts?: { profile?: string, profileId?: string, url?: string, startUrl?: string, desktop?: boolean, desktopMode?: boolean, width?: number, height?: number }) -> Promise<WebAgentSession>
  WebAgentSession fields & methods:
    id: string, profile: string
    navigate(url: string, timeoutMs?: number) -> Promise<object>
    observe(opts?: { redactSecrets?: boolean, includeScreenshot?: boolean, quality?: number, maxWidth?: number, maxTextChars?: number }) -> Promise<object>
    act(actionObj: object) -> Promise<object>
    captureFrame(opts?: { quality?: number, maxWidth?: number }) -> Promise<{ frame: string }>
    startStream(opts?: { fps?: number, quality?: number, maxWidth?: number }, onFrame: (frameObj: object) => void) -> Promise<void>
    stopStream() -> Promise<"Stopped">
    run(runConfig: object, onEvent: (ev: object) => void) -> Promise<object>
    pause() -> Promise<"Paused">
    resume() -> Promise<"Resumed">
    stop() -> Promise<"Stopped">
    touch(normX: number, normY: number) -> Promise<object>
    scroll(normDx: number, normDy: number) -> Promise<object>
    typeText(text: string, submit?: boolean) -> Promise<object>
    pressKey(key: string) -> Promise<object>
    openInTab() -> Promise<{ ok: boolean, url: string, profileId: string }>
    close() -> Promise<"Closed">
- Omni.webAgent.listSessions() -> Promise<Array<object>>
- Omni.webAgent.closeAll() -> Promise<"Closed all">
"""

val PLAYBOOK_SDK_SPEC_AI_STUDIO = """
OMNI PLAYBOOK SDK SPECIFICATION: GOOGLE AI STUDIO (Omni.studio)
Target Host: https://aistudio.google.com

================================================================
1. MULTI-SESSION POOL (CONCURRENT / ISOLATED PROFILES)
================================================================
- Omni.studio.createSession(opts?: CreateOpts) -> Promise<StudioSession>
  CreateOpts:
    profile?: string ("default" | id | name | "random")
    profileId?: string
    model?: string (e.g. "gemini-2.5-flash", "gemini-2.5-pro", "gemini-3-flash-preview", or display name; spaces/underscores auto-converted to hyphens)
    temporaryChat?: boolean (sets ?temporary=true|false on boot URL)
    quotaType?: "TEXT" | "IMAGE" (auto-inferred from model/outputFormat/aspectRatio/resolution if omitted)
    outputFormat?: string
    aspectRatio?: string
    resolution?: string
    bypassHealthGuard?: boolean (default false; blocks profiles with needsVerification or active quota hit)
    allowQuotaFallback?: boolean (default false; allows retrying on a fallback model when quota is hit, while still blocking needsVerification)</find>

  StudioSession properties & methods:
    id: string
    profile: string (resolved profileId)

  - session.configure(configOpts?: ConfigureOpts) -> Promise<"Configured">
    ConfigureOpts:
      sysTitle?: string (preset title; auto-upserted into AI Studio localStorage)
      sysPrompt?: string (system instructions text)
      thinkingLevel?: "Default" | "High" | "Low" | "Minimal" | string
      model?: string
      fallbackEnabled?: boolean (default true)
      temporaryChat?: boolean (default false)
      headlessTurbo?: boolean (default true; spoofs visibility & unchokes rAF)
      outputFormat?: "Images & Text" | "Images Only" | string
      temperature?: number (e.g. 0.0 - 2.0)
      aspectRatio?: string (e.g. "1:1", "16:9", "9:16")
      resolution?: string (e.g. "1K", "2K")

  - session.send(turnOpts: TurnOpts, onProgress?: (p: ProgressEvent) => void) -> Promise<TurnResult>
    TurnOpts:
      prompt: string
      attachments?: Array<string | { name?: string, mime?: string, mimeType?: string, size?: number, data?: string, base64Data?: string }>
        * Strings are read as local file paths and base64-encoded automatically.
        * Text/code files are auto-injected inline via [AIS_METADATA] (0ms upload).
        * Binary/media/PDF/image files are uploaded via file input.
      label?: string (default "Turn")
      saveImages?: boolean (default true; saves generated images to Downloads/<saveDir>)
      saveDir?: string (default "Images")
      includeBase64?: boolean (default false; includes dataUrl on images when true, or when saveImages is false)
      releaseImageMemory?: boolean (default true; trims DOM image textures & wire buffers after turn)
      instantMode?: boolean (default false; bypasses typing jitter delays)
      safePacing?: boolean (default true; enforces 1200-2200ms gap after previous completed turn)

    ProgressEvent (delta-accumulated via wire stream):
      thoughts: string (full accumulated thoughts)
      output: string (full accumulated output)
      deltaThoughts: string (new thoughts chunk)
      deltaOutput: string (new output chunk)
      isFirst: boolean

    TurnResult:
      thoughts: string
      output: string
      images: Array<{ fileName: string, mimeType: string, sizeBytes: number, savedPath?: string, dataUrl?: string }>
      finishReason: number (e.g. 1=STOP, 2=MAX_TOKENS)
      truncated: boolean
      url: string (current prompt URL)
      profileId: string
      telemetry?: {
        usedWire: boolean,
        wireTtftMs: number | null,
        finishReason: number,
        truncated: boolean,
        wireIncomplete: boolean,
        httpStatus: number,
        statusCode: number,
        statusDetails: string,
        chunkCount: number,
        transport: string ("fetch" | "xhr" | "dom"),
        syntaxComplete: boolean,
        aborted: boolean,
        streamDropped: boolean,
        isContinuationStream: boolean,
        durationMs: number,
        outputChars: number,
        thoughtsChars: number,
        imageCount: number
      }

  - session.swapThread(swapOpts: SwapOpts) -> Promise<SwapResult>
    Injects synthetic conversation turns directly into AI Studio's live Angular state without reload.
    SwapOpts:
      turns: Array<{ role: "user" | "model" | "assistant", text: string }>
      sysPrompt?: string
      resetWire?: boolean (default true)
      clearAttachments?: boolean (default true)
      safePacing?: boolean (default true; 1400-2600ms pacing)
    SwapResult:
      { ok: boolean, injectedTurns?: number, chunkTypeKey?: string, resetKeys?: string[], isTemporaryChat?: boolean, domModelTurns?: number, error?: string, diag?: object }

  - session.exportThread() -> Promise<ExportResult>
    Reads live thread from Angular store (or DOM fallback).
    ExportResult:
      { ok: boolean, model?: string, sysPrompt?: string, temporaryChat?: boolean, turnCount?: number, skippedThoughts?: number, includedThoughts?: number, turns?: Array<{ role: "user" | "model", text: string, thought?: boolean }>, error?: string }

  - session.setSystemPrompt(sysPrompt: string) -> Promise<{ ok: boolean, len?: number, error?: string }>
  - session.newChat() -> Promise<"Ready">
  - session.close() -> Promise<"Closed">

================================================================
2. OPEN HYDRATED THREAD IN VISIBLE BROWSER TAB
================================================================
- Omni.studio.openVisibleTab(opts: VisibleTabOpts) -> Promise<{ ok: boolean, profileId: string, message: string }>
  VisibleTabOpts:
    profile?: string
    profileId?: string
    model?: string
    temporaryChat?: boolean (default true)
    sysPrompt?: string
    thinkingLevel?: string ("Default" | "High" | "Low" | "Minimal")
    temperature?: number
    pendingPrompt?: string (prefills prompt textarea ready to run)
    turns?: Array<{ role: "user" | "model" | "assistant", text: string }>
    bypassHealthGuard?: boolean (default false)

================================================================
3. SINGLE-SESSION LEGACY WRAPPERS
================================================================
- Omni.studio.init(profileId?: string, model?: string) -> Promise<"Ready">
- Omni.studio.configure(opts: ConfigureOpts) -> Promise<"Configured">
- Omni.studio.send(opts: TurnOpts, onProgress?: (p: ProgressEvent) => void) -> Promise<{ thoughts: string, output: string, images: Array<CapturedImage>, finishReason?: number, truncated?: boolean }>
- Omni.studio.abort() -> void
- Omni.studio.close() -> void
$SHARED_OMNI_RUNTIME_SPEC
""".trimIndent()

val PLAYBOOK_SDK_SPEC_GEMINI = """
OMNI PLAYBOOK SDK SPECIFICATION: GOOGLE GEMINI (Omni.gemini)
Target Host: https://gemini.google.com/app

================================================================
1. MULTI-SESSION POOL (CONCURRENT / ISOLATED PROFILES)
================================================================
- Omni.gemini.createSession(opts?: CreateOpts) -> Promise<GeminiSession>
  CreateOpts:
    profile?: string ("default" | id | name | "random")
    profileId?: string
    model?: string
    temporaryChat?: boolean (default false)

  GeminiSession properties & methods:
    id: string
    profile: string (resolved profileId)

  - session.configure(configOpts?: ConfigureOpts) -> Promise<"Configured">
    ConfigureOpts:
      model?: string
      temporaryChat?: boolean
      headlessTurbo?: boolean (default true)
      createImage?: boolean (default false; activates image generation tool)
      tool?: "create_image" | "create_images" | string (alias for createImage: true)
      aspectRatio?: string

  - session.send(turnOpts: TurnOpts, onProgress?: (p: ProgressEvent) => void) -> Promise<TurnResult>
    TurnOpts:
      prompt: string
      attachments?: Array<string | { name?: string, mime?: string, mimeType?: string, size?: number, data?: string, base64Data?: string }>
        * Strings are read as local file paths and base64-encoded automatically.
      label?: string (default "Turn")
      saveImages?: boolean (default true; saves generated images to Downloads/<saveDir>)
      saveDir?: string (default "Images")
      includeBase64?: boolean (default false; includes dataUrl on images when true, or when saveImages is false)
      releaseImageMemory?: boolean (default true)
      expectImage?: boolean (default false)

    ProgressEvent:
      thoughts: string (full accumulated thoughts)
      output: string (full accumulated output)
      deltaThoughts: string (new thoughts chunk)
      deltaOutput: string (new output chunk)
      isFirst: boolean

    TurnResult:
      thoughts: string
      output: string
      images: Array<{ fileName: string, mimeType: string, sizeBytes: number, savedPath?: string, dataUrl?: string }>
      url: string (resolved https://gemini.google.com/app/<convId> URL)
      profileId: string

  - session.newChat(opts?: { temporaryChat?: boolean }) -> Promise<"Ready">
  - session.close() -> Promise<"Closed">

================================================================
2. SINGLE-SESSION LEGACY WRAPPERS
================================================================
- Omni.gemini.init(profileId?: string, model?: string, temporaryChat?: boolean) -> Promise<"Ready">
- Omni.gemini.configure(opts: ConfigureOpts) -> Promise<"Configured">
- Omni.gemini.send(opts: TurnOpts, onProgress?: (p: ProgressEvent) => void) -> Promise<{ thoughts: string, output: string, images: Array<CapturedImage> }>
- Omni.gemini.newChat(opts?: { temporaryChat?: boolean }) -> Promise<"Ready">
- Omni.gemini.abort() -> void
- Omni.gemini.close() -> void
$SHARED_OMNI_RUNTIME_SPEC
""".trimIndent()

val PLAYBOOK_SDK_SPEC_CHATGPT = """
OMNI PLAYBOOK SDK SPECIFICATION: CHATGPT (Omni.chatgpt)
Target Host: https://chatgpt.com

================================================================
1. MULTI-SESSION POOL (CONCURRENT / ISOLATED PROFILES)
================================================================
- Omni.chatgpt.createSession(opts?: CreateOpts) -> Promise<ChatGptSession>
  CreateOpts:
    profile?: string ("default" | id | name | "random")
    profileId?: string
    model?: string
    temporaryChat?: boolean (default false; boots https://chatgpt.com/?temporary-chat=true when true)

  ChatGptSession properties & methods:
    id: string
    profile: string (resolved profileId)

  - session.configure(configOpts?: ConfigureOpts) -> Promise<"Configured">
    ConfigureOpts:
      model?: string
      temporaryChat?: boolean
      headlessTurbo?: boolean (default true)

  - session.send(turnOpts: TurnOpts, onProgress?: (p: ProgressEvent) => void) -> Promise<TurnResult>
    TurnOpts:
      prompt: string
      attachments?: Array<string | { name?: string, mime?: string, mimeType?: string, size?: number, data?: string, base64Data?: string }>
        * Strings are read as local file paths and base64-encoded automatically.
      label?: string (default "Turn")

    ProgressEvent:
      thoughts: string (full accumulated thoughts)
      output: string (full accumulated output)
      deltaThoughts: string (new thoughts chunk)
      deltaOutput: string (new output chunk)
      isFirst: boolean

    TurnResult:
      thoughts: string
      output: string
      url: string (resolved https://chatgpt.com/c/<conversationId> URL if persistent)
      profileId: string

  - session.newChat(opts?: { temporaryChat?: boolean }) -> Promise<"Ready">
  - session.close() -> Promise<"Closed">

================================================================
2. SINGLE-SESSION LEGACY WRAPPERS
================================================================
- Omni.chatgpt.init(profileId?: string, model?: string, temporaryChat?: boolean) -> Promise<"Ready">
- Omni.chatgpt.configure(opts: ConfigureOpts) -> Promise<"Configured">
- Omni.chatgpt.send(opts: TurnOpts, onProgress?: (p: ProgressEvent) => void) -> Promise<{ thoughts: string, output: string }>
- Omni.chatgpt.newChat(opts?: { temporaryChat?: boolean }) -> Promise<"Ready">
- Omni.chatgpt.abort() -> void
- Omni.chatgpt.close() -> void
$SHARED_OMNI_RUNTIME_SPEC
""".trimIndent()