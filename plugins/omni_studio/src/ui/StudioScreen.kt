package com.omni.plugin.studio.ui

import android.content.Context
import android.media.MediaPlayer
import android.os.Environment
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omni.hub.api.HostBridge
import com.omni.plugin.studio.converter.AudioToCodeConverter
import com.omni.plugin.studio.converter.ConversionMode
import com.omni.plugin.studio.dsp.Sf2Parser
import com.omni.plugin.studio.dsp.StudioAudioEngine
import com.omni.plugin.studio.model.GmInstruments
import com.omni.plugin.studio.model.StudioSong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit

private val sfHttpClient = OkHttpClient.Builder()
    .connectTimeout(20, TimeUnit.SECONDS)
    .readTimeout(120, TimeUnit.SECONDS)
    .build()

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StudioScreen(
    context: Context,
    bridge: HostBridge,
    engine: StudioAudioEngine
) {
    val scope = rememberCoroutineScope()
    var activeTab by remember { mutableIntStateOf(0) }
    var currentSong by remember { mutableStateOf(StudioSong.velvetBreezePreset()) }
    var codeText by remember(currentSong) { mutableStateOf(currentSong.toJsonString(true)) }
    var codeError by remember { mutableStateOf<String?>(null) }

    var isPlayingCode by remember { mutableStateOf(false) }
    var isPlayingOriginal by remember { mutableStateOf(false) }
    var loopEnabled by remember { mutableStateOf(false) }
    var playPosSec by remember { mutableDoubleStateOf(0.0) }

    var conversionMode by remember { mutableStateOf(ConversionMode.HYBRID_LOSSLESS) }
    var isConverting by remember { mutableStateOf(false) }
    var convertStatus by remember { mutableStateOf("") }
    var lastConversionSummary by remember { mutableStateOf<String?>(null) }
    var originalRefWav by remember { mutableStateOf<File?>(null) }
    var mediaPlayer by remember { mutableStateOf<MediaPlayer?>(null) }

    val sfDir = remember {
        val docs = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS)
        File(docs, ".omni_runtime/soundfonts").apply { mkdirs() }
    }
    val instDir = remember {
        val docs = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS)
        File(docs, ".omni_runtime/instruments").apply { mkdirs() }
    }
    var availableSf2 by remember { mutableStateOf<List<File>>(emptyList()) }
    var activeSf2Name by remember { mutableStateOf<String?>(engine.soundFont?.fileName) }
    var isDownloadingSf2 by remember { mutableStateOf(false) }

    var customInstruments by remember { mutableStateOf(engine.getInstrumentList()) }
    var samplerName by remember { mutableStateOf("MySound") }
    var samplerStartSec by remember { mutableFloatStateOf(0.5f) }
    var samplerLenSec by remember { mutableFloatStateOf(1.2f) }
    var stripRumble by remember { mutableStateOf(true) }
    var isSamplingInst by remember { mutableStateOf(false) }

    fun refreshSoundFonts() {
        availableSf2 = sfDir.listFiles()?.filter { it.extension.equals("sf2", true) }?.sortedBy { it.name } ?: emptyList()
    }

    fun refreshInstruments() {
        val loaded = AudioToCodeConverter.loadSavedInstruments(instDir)
        engine.setInstrumentBank(loaded)
        customInstruments = engine.getInstrumentList()
    }

    fun loadSf2File(file: File) {
        scope.launch {
            try {
                val bank = withContext(Dispatchers.IO) { Sf2Parser.parse(file) }
                engine.soundFont = bank
                activeSf2Name = bank.fileName
                bridge.showToast("Loaded ${bank.fileName} (${bank.presets.size} presets)")
            } catch (e: Exception) {
                bridge.showToast("SF2 parse error: ${e.message}")
            }
        }
    }

    LaunchedEffect(Unit) {
        refreshSoundFonts()
        refreshInstruments()
        val first = availableSf2.firstOrNull()
        if (first != null && engine.soundFont == null) {
            loadSf2File(first)
        }
    }

    fun stopAllAudio() {
        engine.stop()
        isPlayingCode = false
        try {
            mediaPlayer?.stop()
            mediaPlayer?.release()
        } catch (_: Exception) {}
        mediaPlayer = null
        isPlayingOriginal = false
        playPosSec = 0.0
    }

    DisposableEffect(Unit) {
        onDispose { stopAllAudio() }
    }

    fun playConvertedCode() {
        stopAllAudio()
        isPlayingCode = true
        engine.play(
            scope = scope,
            song = currentSong,
            loop = loopEnabled,
            onPositionSec = { playPosSec = it },
            onCompleted = {
                isPlayingCode = false
                playPosSec = 0.0
            }
        )
    }

    fun playOriginalReference() {
        val wav = originalRefWav ?: return
        stopAllAudio()
        try {
            val mp = MediaPlayer().apply {
                setDataSource(wav.absolutePath)
                prepare()
                setOnCompletionListener {
                    isPlayingOriginal = false
                }
                start()
            }
            mediaPlayer = mp
            isPlayingOriginal = true
        } catch (e: Exception) {
            bridge.showToast("Original playback failed: ${e.message}")
        }
    }

    Scaffold(
        containerColor = Color(0xFF0B0E14),
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Omni Studio", fontWeight = FontWeight.Bold, fontSize = 18.sp, color = Color.White)
                        Text(
                            activeSf2Name?.let { "SF2: $it" } ?: "Built-in Synth + Slice Engine",
                            fontSize = 11.sp,
                            color = Color(0xFF94A3B8)
                        )
                    }
                },
                actions = {
                    IconButton(onClick = {
                        stopAllAudio()
                        bridge.close()
                    }) {
                        Icon(Icons.Default.Close, contentDescription = "Close", tint = Color(0xFFF87171))
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color(0xFF131822))
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            // Transport Bar
            Surface(
                color = Color(0xFF131822),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(currentSong.title, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1)
                            Text(
                                "${currentSong.bpm} BPM · ${currentSong.tracks.size} tracks · ${"%.1f".format(currentSong.durationSec)}s" +
                                    if (engine.getSliceCount() > 0) " · ${engine.getSliceCount()} slices" else "",
                                color = Color(0xFF94A3B8),
                                fontSize = 11.sp
                            )
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            FilterChip(
                                selected = loopEnabled,
                                onClick = { loopEnabled = !loopEnabled },
                                label = { Text("Loop", fontSize = 11.sp) }
                            )
                            Button(
                                onClick = { if (isPlayingCode) stopAllAudio() else playConvertedCode() },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (isPlayingCode) Color(0xFFEF4444) else Color(0xFF7C3AED)
                                ),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                            ) {
                                Icon(
                                    if (isPlayingCode) Icons.Default.Close else Icons.Default.PlayArrow,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(if (isPlayingCode) "Stop" else "Play", fontSize = 12.sp)
                            }
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    LinearProgressIndicator(
                        progress = {
                            if (currentSong.durationSec > 0) (playPosSec / currentSong.durationSec).toFloat().coerceIn(0f, 1f) else 0f
                        },
                        modifier = Modifier.fillMaxWidth().height(4.dp),
                        color = Color(0xFFA78BFA),
                        trackColor = Color(0xFF1E293B)
                    )
                }
            }

            TabRow(
                selectedTabIndex = activeTab,
                containerColor = Color(0xFF131822),
                contentColor = Color(0xFFA78BFA)
            ) {
                listOf("Mixer", "Convert", "AI Code", "Sounds").forEachIndexed { idx, title ->
                    Tab(
                        selected = activeTab == idx,
                        onClick = { activeTab = idx },
                        text = { Text(title, fontSize = 12.sp, maxLines = 1) }
                    )
                }
            }

            when (activeTab) {
                // TAB 0: MIXER & PRESETS
                0 -> {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize().padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        item {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                OutlinedButton(
                                    onClick = {
                                        stopAllAudio()
                                        engine.setSliceBank(emptyMap())
                                        currentSong = StudioSong.velvetBreezePreset()
                                    },
                                    modifier = Modifier.weight(1f),
                                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp)
                                ) {
                                    Text("Velvet", fontSize = 11.sp)
                                }
                                OutlinedButton(
                                    onClick = {
                                        stopAllAudio()
                                        engine.setSliceBank(emptyMap())
                                        currentSong = StudioSong.celestialDriftPreset()
                                    },
                                    modifier = Modifier.weight(1f),
                                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp)
                                ) {
                                    Text("Celestial", fontSize = 11.sp)
                                }
                                OutlinedButton(
                                    onClick = {
                                        stopAllAudio()
                                        engine.setSliceBank(emptyMap())
                                        currentSong = StudioSong.silkWhisperPreset()
                                    },
                                    modifier = Modifier.weight(1f),
                                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp)
                                ) {
                                    Text("Silk Whisper", fontSize = 11.sp)
                                }
                            }
                        }

                        items(currentSong.tracks, key = { it.id }) { track ->
                            var showPresetMenu by remember { mutableStateOf(false) }
                            Card(
                                shape = RoundedCornerShape(14.dp),
                                colors = CardDefaults.cardColors(containerColor = Color(0xFF131822)),
                                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.08f))
                            ) {
                                Column(modifier = Modifier.padding(12.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(track.name, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                            val trackSoundLabel = when {
                                                track.role == "sampler" && track.samplerId != null ->
                                                    "Sampled: ${customInstruments.find { it.id == track.samplerId }?.name ?: track.samplerId}"
                                                track.role == "synth" || track.synth != null ->
                                                    "AI Synth (${track.synth?.waveform ?: "warm"})"
                                                else -> GmInstruments.nameFor(track.gmProgram, track.channel)
                                            }
                                            Text(
                                                "$trackSoundLabel · ${track.events.size} events",
                                                color = Color(0xFF94A3B8),
                                                fontSize = 11.sp,
                                                modifier = Modifier.clickable {
                                                    if (track.channel != 9 && track.role != "audio_slice") showPresetMenu = true
                                                }
                                            )
                                            DropdownMenu(expanded = showPresetMenu, onDismissRequest = { showPresetMenu = false }) {
                                                GmInstruments.presets.forEach { (prog, label) ->
                                                    DropdownMenuItem(
                                                        text = { Text("SF2 #$prog: $label", fontSize = 12.sp) },
                                                        onClick = {
                                                            showPresetMenu = false
                                                            currentSong = currentSong.copy(
                                                                tracks = currentSong.tracks.map {
                                                                    if (it.id == track.id) it.copy(
                                                                        role = if (it.role == "synth" || it.role == "sampler") "melody" else it.role,
                                                                        gmProgram = prog,
                                                                        synth = null,
                                                                        samplerId = null
                                                                    ) else it
                                                                }
                                                            )
                                                        }
                                                    )
                                                }
                                                customInstruments.forEach { ci ->
                                                    DropdownMenuItem(
                                                        text = { Text("Sampled: ${ci.name} (Root ${ci.rootMidi})", fontSize = 12.sp, color = Color(0xFFA78BFA)) },
                                                        onClick = {
                                                            showPresetMenu = false
                                                            currentSong = currentSong.copy(
                                                                tracks = currentSong.tracks.map {
                                                                    if (it.id == track.id) it.copy(
                                                                        role = "sampler",
                                                                        samplerId = ci.id,
                                                                        synth = null
                                                                    ) else it
                                                                }
                                                            )
                                                        }
                                                    )
                                                }
                                            }
                                        }

                                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            FilterChip(
                                                selected = track.muted,
                                                onClick = {
                                                    currentSong = currentSong.copy(
                                                        tracks = currentSong.tracks.map {
                                                            if (it.id == track.id) it.copy(muted = !it.muted) else it
                                                        }
                                                    )
                                                },
                                                label = { Text("M", fontSize = 11.sp) }
                                            )
                                            FilterChip(
                                                selected = track.solo,
                                                onClick = {
                                                    currentSong = currentSong.copy(
                                                        tracks = currentSong.tracks.map {
                                                            if (it.id == track.id) it.copy(solo = !it.solo) else it
                                                        }
                                                    )
                                                },
                                                label = { Text("S", fontSize = 11.sp) }
                                            )
                                        }
                                    }

                                    Slider(
                                        value = track.volume,
                                        onValueChange = { v ->
                                            currentSong = currentSong.copy(
                                                tracks = currentSong.tracks.map {
                                                    if (it.id == track.id) it.copy(volume = v) else it
                                                }
                                            )
                                        },
                                        valueRange = 0f..1.5f
                                    )
                                }
                            }
                        }

                        item {
                            Button(
                                onClick = {
                                    scope.launch {
                                        val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                                        val safeName = currentSong.title.replace(Regex("[^a-zA-Z0-9_-]"), "_").take(36)
                                        val outFile = File(downloads, "OmniStudio/${safeName}.wav")
                                        bridge.showToast("Rendering stereo WAV...")
                                        engine.exportWavFile(currentSong, outFile)
                                        bridge.showToast("Saved: Downloads/OmniStudio/${safeName}.wav")
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1F6FEB))
                            ) {
                                Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Export Master Mix (.wav)")
                            }
                        }
                    }
                }

                // TAB 1: UPLOAD SONG -> CONVERT TO CODE + A/B COMPARE
                1 -> {
                    Column(
                        modifier = Modifier.fillMaxSize().padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Card(
                            shape = RoundedCornerShape(14.dp),
                            colors = CardDefaults.cardColors(containerColor = Color(0xFF131822)),
                            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.08f))
                        ) {
                            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text("Audio → Editable Code Converter", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                                Text(
                                    "Upload any song (.mp3, .wav, .m4a), convert it to editable code, then A/B test the original audio directly against the code playback.",
                                    color = Color(0xFF94A3B8),
                                    fontSize = 12.sp
                                )

                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    FilterChip(
                                        selected = conversionMode == ConversionMode.HYBRID_LOSSLESS,
                                        onClick = { conversionMode = ConversionMode.HYBRID_LOSSLESS },
                                        label = { Text("100% Quality Hybrid", fontSize = 11.sp) }
                                    )
                                    FilterChip(
                                        selected = conversionMode == ConversionMode.PURE_NOTE_CODE,
                                        onClick = { conversionMode = ConversionMode.PURE_NOTE_CODE },
                                        label = { Text("Pure Note Code (SF2)", fontSize = 11.sp) }
                                    )
                                }

                                Text(
                                    if (conversionMode == ConversionMode.HYBRID_LOSSLESS)
                                        "• Hybrid Mode slices full stereo audio on beats with AI X-Ray tags (chords, lead notes, drums) + muted reference tracks—100% exact playback & AI-editable."
                                    else
                                        "• Pure Note Mode extracts BPM, drums, bass pitch, chords & melody into pure SoundFont notes (best for rearranging into completely new instruments).",
                                    color = Color(0xFFCBD5E1),
                                    fontSize = 11.sp
                                )

                                Button(
                                    onClick = {
                                        bridge.pickFiles("audio/*", false) { uris ->
                                            val uri = uris.firstOrNull() ?: return@pickFiles
                                            stopAllAudio()
                                            isConverting = true
                                            convertStatus = "Starting audio conversion..."
                                            scope.launch {
                                                try {
                                                    val workDir = File(bridge.getPluginDir(), "converter_work")
                                                    val result = AudioToCodeConverter.convertUriToSong(
                                                        context = context,
                                                        uri = uri,
                                                        displayName = uri.lastPathSegment ?: "uploaded_song",
                                                        mode = conversionMode,
                                                        workDir = workDir,
                                                        onStatus = { msg -> convertStatus = msg }
                                                    )
                                                    engine.setSliceBank(result.slices)
                                                    currentSong = result.song
                                                    originalRefWav = result.originalWavFile
                                                    lastConversionSummary = result.summary
                                                    bridge.showToast("Converted! Ready for A/B Compare")
                                                } catch (e: Exception) {
                                                    bridge.showToast("Convert failed: ${e.message}")
                                                    lastConversionSummary = "Error: ${e.message}"
                                                } finally {
                                                    isConverting = false
                                                }
                                            }
                                        }
                                    },
                                    enabled = !isConverting,
                                    modifier = Modifier.fillMaxWidth(),
                                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF7C3AED))
                                ) {
                                    if (isConverting) {
                                        CircularProgressIndicator(color = Color.White, modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                        Spacer(Modifier.width(8.dp))
                                        Text(convertStatus, fontSize = 12.sp)
                                    } else {
                                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Upload Audio & Convert to Code")
                                    }
                                }
                            }
                        }

                        if (lastConversionSummary != null) {
                            Card(
                                shape = RoundedCornerShape(14.dp),
                                colors = CardDefaults.cardColors(containerColor = Color(0xFF131822)),
                                border = BorderStroke(1.dp, Color(0xFF7C3AED).copy(alpha = 0.4f))
                            ) {
                                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Text("A/B Quality Verification", color = Color(0xFFA78BFA), fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                    Text(lastConversionSummary!!, color = Color(0xFFE2E8F0), fontSize = 12.sp)

                                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                        Button(
                                            onClick = { if (isPlayingOriginal) stopAllAudio() else playOriginalReference() },
                                            enabled = originalRefWav != null,
                                            modifier = Modifier.weight(1f),
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = if (isPlayingOriginal) Color(0xFFEF4444) else Color(0xFF334155)
                                            )
                                        ) {
                                            Text(if (isPlayingOriginal) "Stop Original" else "A: Play Original", fontSize = 12.sp)
                                        }
                                        Button(
                                            onClick = { if (isPlayingCode) stopAllAudio() else playConvertedCode() },
                                            modifier = Modifier.weight(1f),
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = if (isPlayingCode) Color(0xFFEF4444) else Color(0xFF238636)
                                            )
                                        ) {
                                            Text(if (isPlayingCode) "Stop Code" else "B: Play Code", fontSize = 12.sp)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // TAB 2: AI SONG CODE EDITOR
                2 -> {
                    Column(
                        modifier = Modifier.fillMaxSize().padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = {
                                    bridge.copyToClipboard(codeText)
                                },
                                modifier = Modifier.weight(1f),
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1F6FEB))
                            ) {
                                Text("Copy JSON", fontSize = 12.sp)
                            }
                            Button(
                                onClick = {
                                    val clip = bridge.getClipboardText()
                                    if (!clip.isNullOrBlank()) {
                                        val cleaned = clip
                                            .substringAfter("```json", clip)
                                            .substringAfter("```", clip)
                                            .substringBeforeLast("```")
                                            .trim()
                                        codeText = cleaned
                                    } else {
                                        bridge.showToast("Clipboard is empty")
                                    }
                                },
                                modifier = Modifier.weight(1f),
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF334155))
                            ) {
                                Text("Paste", fontSize = 12.sp)
                            }
                            Button(
                                onClick = {
                                    try {
                                        val parsed = StudioSong.fromJsonString(codeText)
                                        codeError = null
                                        currentSong = parsed
                                        playConvertedCode()
                                    } catch (e: Exception) {
                                        codeError = "Invalid JSON: ${e.message}"
                                    }
                                },
                                modifier = Modifier.weight(1f),
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF238636))
                            ) {
                                Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(14.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Apply", fontSize = 12.sp)
                            }
                        }

                        if (codeError != null) {
                            Text(codeError!!, color = Color(0xFFF87171), fontSize = 11.sp)
                        }

                        OutlinedTextField(
                            value = codeText,
                            onValueChange = { codeText = it },
                            textStyle = LocalTextStyle.current.copy(
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                color = Color(0xFFE2E8F0)
                            ),
                            modifier = Modifier.fillMaxWidth().weight(1f),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = Color(0xFF7C3AED),
                                unfocusedBorderColor = Color(0xFF334155),
                                focusedContainerColor = Color(0xFF0F131C),
                                unfocusedContainerColor = Color(0xFF0F131C)
                            )
                        )
                    }
                }

                // TAB 3: SOUNDS (CUSTOM SOUND SAMPLER + SOUNDFONTS .sf2)
                3 -> {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize().padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        item {
                            Card(
                                shape = RoundedCornerShape(14.dp),
                                colors = CardDefaults.cardColors(containerColor = Color(0xFF131822)),
                                border = BorderStroke(1.dp, Color(0xFF7C3AED).copy(alpha = 0.4f))
                            ) {
                                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text("Sample Any Sound → Playable Instrument", color = Color(0xFFA78BFA), fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                    Text(
                                        "Pick any audio clip, capture a clean 0.4s–2.0s moment you love, and play new AI melodies with that exact sound.",
                                        color = Color(0xFF94A3B8),
                                        fontSize = 11.sp
                                    )
                                    OutlinedTextField(
                                        value = samplerName,
                                        onValueChange = { samplerName = it },
                                        label = { Text("Instrument Name", fontSize = 11.sp) },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                    Text("Start At: ${"%.1f".format(samplerStartSec)}s · Length: ${"%.1f".format(samplerLenSec)}s", color = Color.White, fontSize = 11.sp)
                                    Slider(value = samplerStartSec, onValueChange = { samplerStartSec = it }, valueRange = 0f..14f)
                                    Slider(value = samplerLenSec, onValueChange = { samplerLenSec = it }, valueRange = 0.4f..2.2f)

                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                                        Text("Strip low kick/bass rumble (<180Hz)", color = Color(0xFFCBD5E1), fontSize = 11.sp)
                                        Switch(checked = stripRumble, onCheckedChange = { stripRumble = it })
                                    }

                                    Button(
                                        onClick = {
                                            bridge.pickFiles("audio/*", false) { uris ->
                                                val uri = uris.firstOrNull() ?: return@pickFiles
                                                isSamplingInst = true
                                                scope.launch {
                                                    try {
                                                        val inst = AudioToCodeConverter.captureInstrumentSnippet(
                                                            context = context,
                                                            uri = uri,
                                                            name = samplerName.ifBlank { "CustomSound" },
                                                            startSec = samplerStartSec,
                                                            lengthSec = samplerLenSec,
                                                            stripLowRumble = stripRumble,
                                                            outDir = instDir
                                                        )
                                                        engine.putInstrument(inst)
                                                        refreshInstruments()
                                                        bridge.showToast("Saved '${inst.name}' (Pitch MIDI ${inst.rootMidi})!")
                                                        engine.previewInstrument(scope, inst)
                                                    } catch (e: Exception) {
                                                        bridge.showToast("Sample failed: ${e.message}")
                                                    } finally {
                                                        isSamplingInst = false
                                                    }
                                                }
                                            }
                                        },
                                        enabled = !isSamplingInst,
                                        modifier = Modifier.fillMaxWidth(),
                                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF7C3AED))
                                    ) {
                                        Text(if (isSamplingInst) "Capturing..." else "Pick Audio & Save Instrument")
                                    }
                                }
                            }
                        }

                        if (customInstruments.isNotEmpty()) {
                            item {
                                Text("Saved Custom Instruments (${customInstruments.size})", color = Color(0xFF94A3B8), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            }
                            items(customInstruments, key = { it.id }) { inst ->
                                Card(
                                    shape = RoundedCornerShape(12.dp),
                                    colors = CardDefaults.cardColors(containerColor = Color(0xFF131822)),
                                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.08f))
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(inst.name, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                                            Text("id: ${inst.id} · Root MIDI ${inst.rootMidi}", color = Color(0xFF94A3B8), fontSize = 11.sp)
                                        }
                                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Button(
                                                onClick = { engine.previewInstrument(scope, inst) },
                                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                                            ) {
                                                Text("Test", fontSize = 11.sp)
                                            }
                                            OutlinedButton(
                                                onClick = {
                                                    File(instDir, "${inst.id}.wav").delete()
                                                    File(instDir, "${inst.id}.json").delete()
                                                    refreshInstruments()
                                                },
                                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                                            ) {
                                                Text("Del", fontSize = 11.sp, color = Color(0xFFF87171))
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        item {
                            HorizontalDivider(color = Color(0xFF1E293B))
                            Spacer(Modifier.height(6.dp))
                            Text(
                                "SoundFonts (.sf2) — Studio Pianos, Rhodes, Strings, Drums",
                                color = Color(0xFF94A3B8),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }

                        item {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = {
                                        if (isDownloadingSf2) return@Button
                                        isDownloadingSf2 = true
                                        scope.launch {
                                            try {
                                                val target = File(sfDir, "TimGM6mb.sf2")
                                                withContext(Dispatchers.IO) {
                                                    val req = Request.Builder()
                                                        .url("https://raw.githubusercontent.com/craffel/pretty-midi/main/pretty_midi/TimGM6mb.sf2")
                                                        .build()
                                                    val resp = sfHttpClient.newCall(req).execute()
                                                    if (!resp.isSuccessful) error("HTTP ${resp.code}")
                                                    val bytes = resp.body?.bytes() ?: error("Empty download")
                                                    target.writeBytes(bytes)
                                                }
                                                refreshSoundFonts()
                                                loadSf2File(target)
                                            } catch (e: Exception) {
                                                bridge.showToast("Download failed: ${e.message}")
                                            } finally {
                                                isDownloadingSf2 = false
                                            }
                                        }
                                    },
                                    enabled = !isDownloadingSf2,
                                    modifier = Modifier.weight(1f),
                                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1F6FEB))
                                ) {
                                    if (isDownloadingSf2) {
                                        CircularProgressIndicator(color = Color.White, modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                        Spacer(Modifier.width(6.dp))
                                        Text("Downloading...", fontSize = 12.sp)
                                    } else {
                                        Text("Download TimGM6mb.sf2", fontSize = 11.sp)
                                    }
                                }

                                OutlinedButton(
                                    onClick = {
                                        bridge.pickFiles("*/*", false) { uris ->
                                            val uri = uris.firstOrNull() ?: return@pickFiles
                                            scope.launch {
                                                try {
                                                    val dest = File(sfDir, "custom_${System.currentTimeMillis()}.sf2")
                                                    withContext(Dispatchers.IO) {
                                                        context.contentResolver.openInputStream(uri)?.use { inp ->
                                                            dest.outputStream().use { out -> inp.copyTo(out) }
                                                        } ?: error("Cannot read selected file")
                                                    }
                                                    refreshSoundFonts()
                                                    loadSf2File(dest)
                                                } catch (e: Exception) {
                                                    bridge.showToast("Import failed: ${e.message}")
                                                }
                                            }
                                        }
                                    }
                                ) {
                                    Text("Import .sf2", fontSize = 11.sp)
                                }
                            }
                        }

                        items(availableSf2, key = { it.absolutePath }) { file ->
                            val isActive = activeSf2Name == file.name
                            Card(
                                shape = RoundedCornerShape(12.dp),
                                colors = CardDefaults.cardColors(containerColor = Color(0xFF131822)),
                                border = BorderStroke(1.dp, if (isActive) Color(0xFF3FB950) else Color.White.copy(alpha = 0.08f)),
                                modifier = Modifier.fillMaxWidth().clickable { loadSf2File(file) }
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column {
                                        Text(file.name, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                                        Text("${file.length() / (1024 * 1024)} MB", color = Color(0xFF94A3B8), fontSize = 11.sp)
                                    }
                                    if (isActive) {
                                        Text("ACTIVE", color = Color(0xFF3FB950), fontWeight = FontWeight.Bold, fontSize = 11.sp)
                                    } else {
                                        Icon(Icons.Default.Refresh, contentDescription = "Load", tint = Color(0xFF58A6FF))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}