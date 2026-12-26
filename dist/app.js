const invoke = window.__TAURI__?.core?.invoke;

const state = {
  view: "home",
  platform: "all",
  activePlaylistId: null,
  playlists: [],
  recentTracks: [],
  searchResults: [],
  localTracks: [],
  queue: [],
  currentIndex: -1,
  shuffle: false,
  repeat: false,
  drawerOpen: false,
  drawerTab: "lyrics",
  lyrics: [],
  activeLyricIdx: -1,
  focusMode: false,
  cloudUser: null,
  cloudMode: false,
  localAvailability: new Map(),
};

const audio = document.getElementById("audio");
const contentArea = document.getElementById("contentArea");
const playlistList = document.getElementById("playlistList");
const sideDrawer = document.getElementById("sideDrawer");
const drawerBody = document.getElementById("drawerBody");
const toastEl = document.getElementById("toast");
const ambientBg = document.getElementById("ambientBg");
const focusVideoBackdrop = document.getElementById("focusVideoBackdrop");
const focusBgVideo = document.getElementById("focusBgVideo");

// Web Audio API real-time FFT analyzer — Pure Smooth Liquid Wave Timeline (NO vertical bars)
let audioCtx = null;
let analyser = null;
let freqData = null;
let timeData = null;
const SPEC_POINTS = 56;
let smoothedSpec = new Float32Array(SPEC_POINTS);
let rafId = null;
let wavePalette = "prism"; // double-click wave to toggle "prism" (cyan/violet) or "emerald" (mint/cyan)
let playRequestId = 0;
let currentVideoUrl = null;
let loadedVideoUrl = null;
let currentBaseStreamUrl = null;
let isAudioBuffering = false;
let isRecoveringAudio = false;
let audioRecoveryAttempts = 0;
let lastAudioProgressTime = -1;
let lastAudioProgressAt = 0;
let audioWatchdogTimer = null;

function isAudioActivelyPlaying() {
  return (
    Boolean(audio.src) &&
    !audio.paused &&
    !audio.ended &&
    audio.readyState >= 3 &&
    !isAudioBuffering &&
    !isRecoveringAudio &&
    pendingSeekTime === null &&
    !scrubState.canvas
  );
}

function resetAudioHealth(resetAttempts = true) {
  isAudioBuffering = false;
  lastAudioProgressTime = Number.isFinite(audio.currentTime) ? audio.currentTime : 0;
  lastAudioProgressAt = performance.now();
  if (resetAttempts) {
    audioRecoveryAttempts = 0;
  }
}

function appendCacheBuster(url) {
  const base = String(url || "").replace(/[?&]r=\d+/g, "");
  const sep = base.includes("?") ? "&" : "?";
  return `${base}${sep}r=${Date.now()}`;
}

function waitForAudioSeekable(reqId, timeoutMs = 9000) {
  return new Promise((resolve, reject) => {
    if (reqId !== playRequestId) {
      reject(new Error("superseded"));
      return;
    }
    if (audio.readyState >= 1) {
      resolve();
      return;
    }
    let done = false;
    const cleanup = () => {
      audio.removeEventListener("loadedmetadata", onReady);
      audio.removeEventListener("canplay", onReady);
      audio.removeEventListener("error", onErr);
      clearTimeout(timer);
    };
    const onReady = () => {
      if (done) return;
      done = true;
      cleanup();
      resolve();
    };
    const onErr = () => {
      if (done) return;
      done = true;
      cleanup();
      reject(new Error("audio load error"));
    };
    const timer = setTimeout(() => {
      if (done) return;
      done = true;
      cleanup();
      reject(new Error("audio reload timeout"));
    }, timeoutMs);
    audio.addEventListener("loadedmetadata", onReady);
    audio.addEventListener("canplay", onReady);
    audio.addEventListener("error", onErr);
  });
}

async function recoverStalledAudio(reason) {
  if (isRecoveringAudio) return;
  const track = state.queue[state.currentIndex];
  if (!track || !audio.src || audio.ended) return;

  const myReq = playRequestId;
  if (audioRecoveryAttempts >= 3) {
    focusBgVideo?.pause();
    updatePlayButtons(false);
    showToast("Stream interrupted — click Play to resume.", 4000);
    return;
  }

  audioRecoveryAttempts++;
  isRecoveringAudio = true;
  isAudioBuffering = true;
  focusBgVideo?.pause();

  const savedPos = Number.isFinite(audio.currentTime) && audio.currentTime > 0 ? audio.currentTime : 0;
  const isLocal = isLocalTrack(track);
  const forceFreshUrl = !isLocal && audioRecoveryAttempts >= 2;

  console.warn(`[GlassWave] Audio stall recovery #${audioRecoveryAttempts} (${reason}) at ${savedPos.toFixed(2)}s`);

  try {
    let nextStreamUrl = currentBaseStreamUrl || audio.src;
    if (forceFreshUrl && invoke) {
      const refreshed = await callBackend("refresh_track_stream", { track });
      if (myReq !== playRequestId) return;
      nextStreamUrl = refreshed.stream_url;
      currentBaseStreamUrl = refreshed.stream_url;
      if (refreshed.video_url) {
        currentVideoUrl = refreshed.video_url;
      }
    } else {
      nextStreamUrl = appendCacheBuster(nextStreamUrl);
    }

    if (myReq !== playRequestId) return;

    initAudioVisualizer();
    if (audioCtx && audioCtx.state === "suspended") {
      await audioCtx.resume().catch(() => {});
    }

    audio.pause();
    audio.src = nextStreamUrl;
    audio.load();
    await waitForAudioSeekable(myReq, 10000);
    if (myReq !== playRequestId) return;

    if (savedPos > 0.25 && Number.isFinite(audio.duration) && audio.duration > 0) {
      audio.currentTime = Math.min(savedPos, Math.max(0, audio.duration - 0.2));
    }

    await audio.play();
    if (myReq !== playRequestId) return;

    resetSmoothClock();
    resetAudioHealth(false);
    updatePlayButtons(true);
    startVisualizerLoop();
    startLyricLoop();
    updateFocusVideoPlayback();
  } catch (err) {
    if (myReq !== playRequestId) return;
    console.warn("[GlassWave] Audio recovery attempt failed:", err);
    if (audioRecoveryAttempts < 3) {
      isRecoveringAudio = false;
      setTimeout(() => {
        if (myReq === playRequestId && !audio.ended) {
          recoverStalledAudio("retry");
        }
      }, 650);
      return;
    }
    focusBgVideo?.pause();
    updatePlayButtons(false);
    showToast("Stream stalled — click Play to resume.", 4000);
  } finally {
    isRecoveringAudio = false;
  }
}

const isMobileWebView = /Android|iPhone|iPad|iPod/i.test(navigator.userAgent || "");

document.addEventListener("visibilitychange", () => {
  lastAudioProgressAt = performance.now();
  if (document.hidden) {
    focusBgVideo?.pause();
  } else if (!audio.paused) {
    startVisualizerLoop();
    startLyricLoop();
    updateFocusVideoPlayback();
  }
});

function startAudioWatchdog() {
  if (audioWatchdogTimer) return;
  audioWatchdogTimer = setInterval(() => {
    if (document.hidden || !audio.src || audio.paused || audio.ended) {
      lastAudioProgressAt = performance.now();
      return;
    }
    if (pendingSeekTime !== null || scrubState.canvas || isRecoveringAudio) {
      lastAudioProgressAt = performance.now();
      return;
    }

    // Wake AudioContext if Windows / Bluetooth audio suspended it
    if (audioCtx && audioCtx.state === "suspended") {
      audioCtx.resume().catch(() => {});
    }

    const now = performance.now();
    const ct = Number.isFinite(audio.currentTime) ? audio.currentTime : 0;

    if (Math.abs(ct - lastAudioProgressTime) > 0.05) {
      lastAudioProgressTime = ct;
      lastAudioProgressAt = now;
      if (audioRecoveryAttempts > 0 && audio.readyState >= 3) {
        audioRecoveryAttempts = 0;
      }
      return;
    }

    // Audio is not advancing — pause background video immediately if stalled > 1.5s
    if (now - lastAudioProgressAt > 1500 && focusBgVideo && !focusBgVideo.paused) {
      focusBgVideo.pause();
    }

    // Auto-recover only after genuine prolonged freeze (7s on mobile, 4.5s on desktop)
    const stallThreshold = isMobileWebView ? 7000 : 4500;
    if (now - lastAudioProgressAt > stallThreshold) {
      recoverStalledAudio("watchdog-freeze");
    }
  }, 1000);
}

let lastVideoHardSeekAt = 0;
let videoLoadDelayTimer = null;

function setFocusVideoReady(ready) {
  focusVideoBackdrop?.classList.toggle("ready", Boolean(ready));
  document.body.classList.toggle("focus-video-ready", Boolean(ready));
}

function clearFocusVideo() {
  clearTimeout(videoLoadDelayTimer);
  videoLoadDelayTimer = null;
  currentVideoUrl = null;
  loadedVideoUrl = null;
  lastVideoHardSeekAt = 0;
  setFocusVideoReady(false);
  if (focusBgVideo) {
    focusBgVideo.pause();
    focusBgVideo.playbackRate = 1.0;
    if (focusBgVideo.getAttribute("src")) {
      focusBgVideo.removeAttribute("src");
      focusBgVideo.load();
    }
  }
}

function syncFocusVideoTime(targetSec, force = false) {
  if (!focusBgVideo || !state.focusMode || !loadedVideoUrl) return;
  if (!Number.isFinite(targetSec) || targetSec < 0) return;
  if (focusBgVideo.readyState < 1 || focusBgVideo.seeking) return;

  const maxDur = Number.isFinite(focusBgVideo.duration) && focusBgVideo.duration > 0
    ? Math.max(0, focusBgVideo.duration - 0.1)
    : targetSec;
  const clamped = Math.min(targetSec, maxDur);
  const drift = clamped - (focusBgVideo.currentTime || 0);
  const absDrift = Math.abs(drift);
  const now = performance.now();

  // Only hard-seek on explicit seek/open (`force`) or large drift (> 2.5s, throttled to once per 4s).
  // Hard-seeking more often flushes Android MediaCodec keyframes and causes video micro-freezes.
  if (force || (absDrift > 2.5 && now - lastVideoHardSeekAt > 4000)) {
    lastVideoHardSeekAt = now;
    try {
      focusBgVideo.playbackRate = 1.0;
      focusBgVideo.currentTime = clamped;
    } catch {}
    return;
  }

  // Smooth drift correction via playbackRate (zero decoder flush, zero stutter)
  if (!focusBgVideo.paused) {
    if (drift > 0.35) {
      if (focusBgVideo.playbackRate !== 1.06) focusBgVideo.playbackRate = 1.06;
    } else if (drift < -0.35) {
      if (focusBgVideo.playbackRate !== 0.94) focusBgVideo.playbackRate = 0.94;
    } else if (absDrift < 0.20 && focusBgVideo.playbackRate !== 1.0) {
      focusBgVideo.playbackRate = 1.0;
    }
  }
}

function updateFocusVideoPlayback() {
  if (!focusBgVideo) return;
  if (document.hidden || !state.focusMode || !currentVideoUrl) {
    clearTimeout(videoLoadDelayTimer);
    videoLoadDelayTimer = null;
    focusBgVideo.pause();
    focusBgVideo.playbackRate = 1.0;
    if (!currentVideoUrl) setFocusVideoReady(false);
    return;
  }

  if (loadedVideoUrl !== currentVideoUrl) {
    clearTimeout(videoLoadDelayTimer);
    const targetUrl = currentVideoUrl;
    const startLoad = () => {
      if (!state.focusMode || currentVideoUrl !== targetUrl) return;
      loadedVideoUrl = targetUrl;
      lastVideoHardSeekAt = 0;
      setFocusVideoReady(false);
      focusBgVideo.muted = true;
      focusBgVideo.playbackRate = 1.0;
      focusBgVideo.src = targetUrl;
      focusBgVideo.load();
    };
    if (isMobileWebView) {
      // Give audio 250ms head start on mobile so it grabs network + decoder cleanly first
      videoLoadDelayTimer = setTimeout(startLoad, 250);
    } else {
      startLoad();
    }
    return;
  }

  syncFocusVideoTime(getDisplayTime(), false);
  if (isAudioActivelyPlaying()) {
    if (focusBgVideo.paused) {
      focusBgVideo.play().catch(() => {});
    }
  } else {
    focusBgVideo.pause();
  }
}

if (focusBgVideo) {
  focusBgVideo.addEventListener("loadedmetadata", () => {
    if (!state.focusMode || !loadedVideoUrl) return;
    syncFocusVideoTime(getDisplayTime(), true);
  });
  focusBgVideo.addEventListener("loadeddata", () => {
    if (!state.focusMode || !loadedVideoUrl) return;
    syncFocusVideoTime(getDisplayTime(), true);
    if (isAudioActivelyPlaying()) {
      focusBgVideo.play().catch(() => {});
    } else {
      focusBgVideo.pause();
    }
    setFocusVideoReady(true);
  });
  focusBgVideo.addEventListener("canplay", () => {
    if (!state.focusMode || !loadedVideoUrl) return;
    if (isAudioActivelyPlaying() && focusBgVideo.paused) {
      focusBgVideo.play().catch(() => {});
    }
  });
  focusBgVideo.addEventListener("playing", () => {
    if (!state.focusMode || !loadedVideoUrl || !isAudioActivelyPlaying()) {
      focusBgVideo.pause();
      return;
    }
    setFocusVideoReady(true);
  });
  focusBgVideo.addEventListener("error", () => {
    setFocusVideoReady(false);
  });
}
let lyricRafId = null;
let lastLyricFrameTime = 0;
const smoothClock = { audioTime: 0, perfTime: 0 };
const lyricScroll = {
  focus: { pos: 0, target: null, manualUntil: 0, initialized: false },
  drawer: { pos: 0, target: null, manualUntil: 0, initialized: false },
};

const scrubState = { canvas: null, frac: null };
let seekSeq = 0;
let pendingSeekTime = null;
let resumeAfterSeek = false;
let seekSafetyTimer = null;

function getDisplayTime() {
  const dur = Number.isFinite(audio.duration) && audio.duration > 0 ? audio.duration : 0;
  if (scrubState.canvas && scrubState.frac !== null && dur > 0) {
    return scrubState.frac * dur;
  }
  if (pendingSeekTime !== null) {
    return pendingSeekTime;
  }
  return Number.isFinite(audio.currentTime) ? audio.currentTime : 0;
}

function updateTimeLabels(curSecs, durSecs) {
  const cur = fmtTime(curSecs);
  const dur = fmtTime(durSecs);
  document.getElementById("curTime").textContent = cur;
  document.getElementById("durTime").textContent = dur;
  const fc = document.getElementById("focusCurTime");
  const fd = document.getElementById("focusDurTime");
  if (fc) fc.textContent = cur;
  if (fd) fd.textContent = dur;
}

function cancelPendingSeek() {
  seekSeq++;
  clearTimeout(seekSafetyTimer);
  seekSafetyTimer = null;
  pendingSeekTime = null;
  resumeAfterSeek = false;
  scrubState.canvas = null;
  scrubState.frac = null;
}

function finishPendingSeek() {
  clearTimeout(seekSafetyTimer);
  seekSafetyTimer = null;
  const shouldPlay = resumeAfterSeek;
  pendingSeekTime = null;
  resumeAfterSeek = false;
  resetSmoothClock();
  const pos = Number.isFinite(audio.currentTime) ? audio.currentTime : 0;
  if (Number.isFinite(audio.duration) && audio.duration > 0) {
    updateTimeLabels(pos, audio.duration);
  }
  syncActiveLyric(pos, false);
  redrawStaticTimeline();
  syncFocusVideoTime(pos, true);
  if (shouldPlay && audio.src) {
    audio.play().then(() => {
      updatePlayButtons(true);
      startVisualizerLoop();
      startLyricLoop();
      updateFocusVideoPlayback();
    }).catch(() => {
      updatePlayButtons(false);
    });
  } else {
    updateFocusVideoPlayback();
  }
}

function commitSeek(targetSec) {
  if (!Number.isFinite(audio.duration) || audio.duration <= 0) return;
  const maxPos = Math.max(0, audio.duration - 0.05);
  const clamped = Math.min(Math.max(0, targetSec), maxPos);
  const mySeek = ++seekSeq;
  const shouldResume = !audio.paused || resumeAfterSeek;

  clearTimeout(seekSafetyTimer);
  pendingSeekTime = clamped;
  resumeAfterSeek = shouldResume;

  // Immediately stop stale audio buffer from playing while the new byte range seeks
  if (shouldResume && !audio.paused) {
    audio.pause();
  }
  focusBgVideo?.pause();

  updateTimeLabels(clamped, audio.duration);
  redrawStaticTimeline();
  syncActiveLyric(clamped, false);
  startLyricLoop();

  try {
    audio.currentTime = clamped;
  } catch {
    cancelPendingSeek();
    return;
  }

  if (!audio.seeking) {
    finishPendingSeek();
    return;
  }

  seekSafetyTimer = setTimeout(() => {
    if (mySeek !== seekSeq) return;
    finishPendingSeek();
  }, 2500);
}

function getSmoothAudioTime(now) {
  if (scrubState.canvas && scrubState.frac !== null) {
    return getDisplayTime();
  }
  if (pendingSeekTime !== null) {
    return pendingSeekTime;
  }
  const ct = Number.isFinite(audio.currentTime) ? audio.currentTime : 0;
  if (ct !== smoothClock.audioTime) {
    smoothClock.audioTime = ct;
    smoothClock.perfTime = now;
  }
  if (!audio.paused && audio.readyState >= 2) {
    const dt = Math.min(0.075, Math.max(0, (now - smoothClock.perfTime) / 1000));
    return ct + dt * (audio.playbackRate || 1);
  }
  return ct;
}

function resetSmoothClock() {
  smoothClock.audioTime = Number.isFinite(audio.currentTime) ? audio.currentTime : 0;
  smoothClock.perfTime = performance.now();
}

function setLyricScrollTarget(key, container, activeEl, instant = false) {
  if (!container || !activeEl) return;
  const st = lyricScroll[key];
  const contRect = container.getBoundingClientRect();
  if (contRect.height <= 0) return;
  const elRect = activeEl.getBoundingClientRect();
  const rawTarget = container.scrollTop + (elRect.top - contRect.top) - contRect.height * 0.38 + elRect.height * 0.5;
  const maxScroll = Math.max(0, container.scrollHeight - container.clientHeight);
  const clamped = Math.min(maxScroll, Math.max(0, rawTarget));

  st.target = clamped;
  if (instant || !st.initialized) {
    st.pos = clamped;
    st.initialized = true;
    container.scrollTop = clamped;
  } else if (performance.now() >= st.manualUntil && Math.abs(container.scrollTop - st.pos) > 3) {
    st.pos = container.scrollTop;
  }
}

function bindManualLyricScroll(container, key) {
  if (!container || container._manualScrollBound) return;
  container._manualScrollBound = true;
  const pauseAuto = () => {
    lyricScroll[key].manualUntil = performance.now() + 2800;
    lyricScroll[key].pos = container.scrollTop;
  };
  container.addEventListener("wheel", pauseAuto, { passive: true });
  container.addEventListener("touchstart", pauseAuto, { passive: true });
}

function stepSmoothLyricScroll(key, container, now, dt) {
  if (!container) return false;
  const st = lyricScroll[key];
  if (st.target === null || now < st.manualUntil) return false;
  const diff = st.target - st.pos;
  if (Math.abs(diff) < 0.35) {
    if (st.pos !== st.target) {
      st.pos = st.target;
      container.scrollTop = st.pos;
    }
    return false;
  }
  const ease = 1 - Math.exp(-6.5 * dt);
  st.pos += diff * ease;
  container.scrollTop = st.pos;
  return true;
}

function startLyricLoop() {
  if (lyricRafId) return;
  lastLyricFrameTime = performance.now();

  function frame(now) {
    const dt = Math.min(0.05, Math.max(0.001, (now - lastLyricFrameTime) / 1000));
    lastLyricFrameTime = now;

    const focusVisible = state.focusMode;
    const drawerLyricsVisible = state.drawerOpen && state.drawerTab === "lyrics";

    if (state.lyrics.length && (focusVisible || drawerLyricsVisible)) {
      const pos = getSmoothAudioTime(now);
      syncActiveLyric(pos, false);
    }

    let scrolling = false;
    if (focusVisible) {
      const focusList = document.getElementById("focusLyricsList");
      if (stepSmoothLyricScroll("focus", focusList, now, dt)) scrolling = true;
    }
    if (drawerLyricsVisible) {
      if (stepSmoothLyricScroll("drawer", drawerBody, now, dt)) scrolling = true;
    }

    const keepRunning = (focusVisible || drawerLyricsVisible) && ((!audio.paused && state.lyrics.length > 0) || scrolling);
    if (keepRunning) {
      lyricRafId = requestAnimationFrame(frame);
    } else {
      lyricRafId = null;
    }
  }

  lyricRafId = requestAnimationFrame(frame);
}

const WAVE_THEMES = {
  prism: {
    ribbonFillTop: "rgba(56, 189, 248, 0.34)",
    ribbonFillMid: "rgba(168, 85, 247, 0.26)",
    ribbonStroke: "rgba(125, 211, 252, 0.90)",
    ribbonGlow: "#38bdf8",
    splineStroke: "#f5f3ff",
    splineGlow: "#c084fc",
    axisPlayed: "#e0f2fe",
    axisUnplayed: "rgba(255, 255, 255, 0.24)",
    playhead: "#ffffff",
    playheadGlow: "#67e8f9",
  },
  emerald: {
    ribbonFillTop: "rgba(34, 211, 238, 0.32)",
    ribbonFillMid: "rgba(29, 185, 84, 0.26)",
    ribbonStroke: "rgba(103, 232, 249, 0.88)",
    ribbonGlow: "#22d3ee",
    splineStroke: "#ecfdf5",
    splineGlow: "#34d399",
    axisPlayed: "#d1fae5",
    axisUnplayed: "rgba(255, 255, 255, 0.24)",
    playhead: "#ffffff",
    playheadGlow: "#34d399",
  },
};

function initAudioVisualizer() {
  // On Android/mobile WebView, routing <audio> through AudioContext.createMediaElementSource
  // moves audio off Android's hardware AudioTrack pipeline and causes frequent stalls/freezes.
  // Keep native direct audio output on mobile and use organic wave motion instead.
  if (isMobileWebView) {
    return;
  }
  if (audioCtx) {
    if (audioCtx.state === "suspended") audioCtx.resume();
    return;
  }
  const Ctx = window.AudioContext || window.webkitAudioContext;
  try {
    audioCtx = new Ctx({ latencyHint: "playback" });
  } catch {
    audioCtx = new Ctx();
  }
  audioCtx.onstatechange = () => {
    if (audioCtx && audioCtx.state === "suspended" && !audio.paused && !audio.ended) {
      audioCtx.resume().catch(() => {});
    }
  };
  const src = audioCtx.createMediaElementSource(audio);
  analyser = audioCtx.createAnalyser();
  analyser.fftSize = 256;
  analyser.smoothingTimeConstant = 0.80;
  src.connect(analyser);
  analyser.connect(audioCtx.destination);
  freqData = new Uint8Array(analyser.frequencyBinCount);
  timeData = new Uint8Array(analyser.frequencyBinCount);
}

function traceSmoothPath(ctx, pts) {
  ctx.moveTo(pts[0].x, pts[0].y);
  for (let i = 0; i < pts.length - 1; i++) {
    const mx = (pts[i].x + pts[i + 1].x) * 0.5;
    const my = (pts[i].y + pts[i + 1].y) * 0.5;
    ctx.quadraticCurveTo(pts[i].x, pts[i].y, mx, my);
  }
  const last = pts[pts.length - 1];
  ctx.lineTo(last.x, last.y);
}

function drawPureWaveLayers(ctx, w, h, cy, maxHalfH, upperPts, lowerPts, splinePts, theme, dpr, isFocus, played) {
  ctx.save();
  ctx.globalAlpha = played ? 1.0 : 0.28;

  // Translucent liquid glass ribbon (mirrored top & bottom, zero vertical bars)
  const ribbonGrad = ctx.createLinearGradient(0, cy - maxHalfH, 0, cy + maxHalfH);
  ribbonGrad.addColorStop(0, theme.ribbonFillTop);
  ribbonGrad.addColorStop(0.5, theme.ribbonFillMid);
  ribbonGrad.addColorStop(1, theme.ribbonFillTop);

  ctx.beginPath();
  traceSmoothPath(ctx, upperPts);
  for (let i = lowerPts.length - 1; i >= 0; i--) {
    const p = lowerPts[i];
    if (i > 0) {
      const prev = lowerPts[i - 1];
      ctx.quadraticCurveTo(p.x, p.y, (p.x + prev.x) * 0.5, (p.y + prev.y) * 0.5);
    } else {
      ctx.lineTo(p.x, p.y);
    }
  }
  ctx.closePath();
  ctx.fillStyle = ribbonGrad;
  ctx.fill();

  // Soft neon outer glass contours
  ctx.strokeStyle = theme.ribbonStroke;
  ctx.lineWidth = (isFocus ? 1.5 : 1.1) * dpr;
  if (played) {
    ctx.shadowColor = theme.ribbonGlow;
    ctx.shadowBlur = (isFocus ? 12 : 7) * dpr;
  }
  ctx.beginPath();
  traceSmoothPath(ctx, upperPts);
  ctx.stroke();

  ctx.beginPath();
  traceSmoothPath(ctx, lowerPts);
  ctx.stroke();

  // Crisp glowing foreground waveform spline
  ctx.beginPath();
  traceSmoothPath(ctx, splinePts);
  ctx.strokeStyle = theme.splineStroke;
  ctx.lineWidth = (isFocus ? 2.1 : 1.5) * dpr;
  if (played) {
    ctx.shadowColor = theme.splineGlow;
    ctx.shadowBlur = (isFocus ? 14 : 8) * dpr;
  }
  ctx.stroke();

  ctx.restore();
}

function renderWaveTimeline(canvas, now, isFocus) {
  if (!canvas) return;
  const ctx = canvas.getContext("2d");
  const dpr = window.devicePixelRatio || 1;
  const cssW = Math.max(180, canvas.clientWidth || (isFocus ? 860 : 480));
  const cssH = Math.max(32, canvas.clientHeight || (isFocus ? 68 : 36));
  const targetW = Math.round(cssW * dpr);
  const targetH = Math.round(cssH * dpr);
  if (canvas.width !== targetW || canvas.height !== targetH) {
    canvas.width = targetW;
    canvas.height = targetH;
  }

  ctx.clearRect(0, 0, canvas.width, canvas.height);
  const w = canvas.width;
  const h = canvas.height;
  const cy = h * 0.5;
  const maxHalfH = h * 0.42;
  const theme = WAVE_THEMES[wavePalette] || WAVE_THEMES.prism;
  const t = now * 0.0035;

  const frac = (Number.isFinite(audio.duration) && audio.duration > 0)
    ? Math.min(1, Math.max(0, getDisplayTime() / audio.duration))
    : 0;
  const playX = frac * w;

  // Build smooth wave geometry (with gentle idle curve so timeline is always visible)
  const upperPts = [];
  const lowerPts = [];
  const splinePts = [];
  for (let i = 0; i < SPEC_POINTS; i++) {
    const norm = i / (SPEC_POINTS - 1);
    const x = norm * w;
    // Smooth edge taper so ends meet the timestamps cleanly
    const edgeFade = Math.sin(norm * Math.PI);
    const env = Math.pow(edgeFade, 0.75);
    const audioAmp = smoothedSpec[i];
    const idleAmp = 0.06 * env;
    const amp = Math.max(idleAmp, audioAmp * env);

    const breathe = 0.80 + 0.20 * Math.sin(norm * 16 + t);
    const yOff = amp * maxHalfH * breathe;
    upperPts.push({ x, y: cy - yOff });
    lowerPts.push({ x, y: cy + yOff * 0.88 });

    const td = (timeData && !audio.paused)
      ? ((timeData[Math.floor(norm * (timeData.length - 1))] - 128) / 128)
      : 0;
    const waveY = cy + (td * 0.65 + Math.sin(norm * 18 - t * 1.2) * amp * 0.78) * maxHalfH * env;
    splinePts.push({ x, y: waveY });
  }

  // Subtle unplayed center baseline
  ctx.save();
  ctx.strokeStyle = theme.axisUnplayed;
  ctx.lineWidth = 1.2 * dpr;
  ctx.beginPath();
  ctx.moveTo(0, cy);
  ctx.lineTo(w, cy);
  ctx.stroke();
  ctx.restore();

  // Pass 1: Unplayed wave (right of playhead, softly dimmed)
  ctx.save();
  ctx.beginPath();
  ctx.rect(playX, 0, w - playX, h);
  ctx.clip();
  drawPureWaveLayers(ctx, w, h, cy, maxHalfH, upperPts, lowerPts, splinePts, theme, dpr, isFocus, false);
  ctx.restore();

  // Pass 2: Played wave (left of playhead, vibrant neon glow)
  if (playX > 0.5) {
    ctx.save();
    ctx.beginPath();
    ctx.rect(0, 0, playX, h);
    ctx.clip();

    // Glowing played center line
    ctx.strokeStyle = theme.axisPlayed;
    ctx.lineWidth = 1.6 * dpr;
    ctx.shadowColor = theme.ribbonGlow;
    ctx.shadowBlur = 8 * dpr;
    ctx.beginPath();
    ctx.moveTo(0, cy);
    ctx.lineTo(playX, cy);
    ctx.stroke();

    drawPureWaveLayers(ctx, w, h, cy, maxHalfH, upperPts, lowerPts, splinePts, theme, dpr, isFocus, true);
    ctx.restore();
  }

  // Playhead orb sitting cleanly on the wave timeline
  ctx.save();
  ctx.beginPath();
  ctx.arc(Math.max(4 * dpr, Math.min(w - 4 * dpr, playX)), cy, (isFocus ? 4.5 : 3.6) * dpr, 0, Math.PI * 2);
  ctx.fillStyle = theme.playhead;
  ctx.shadowColor = theme.playheadGlow;
  ctx.shadowBlur = 12 * dpr;
  ctx.fill();
  ctx.restore();
}

function startVisualizerLoop() {
  if (rafId) return;
  const barCanvas = document.getElementById("eqCanvas");
  const focusCanvas = document.getElementById("focusWaveCanvas");
  let lastMobilePaint = 0;

  function frame(now) {
    if (document.hidden) {
      rafId = null;
      return;
    }
    if (isMobileWebView && now - lastMobilePaint < 33) {
      if (!audio.paused) {
        rafId = requestAnimationFrame(frame);
      } else {
        rafId = null;
      }
      return;
    }
    lastMobilePaint = now;

    if (analyser && !audio.paused) {
      analyser.getByteFrequencyData(freqData);
      analyser.getByteTimeDomainData(timeData);
    }

    const tSec = now * 0.0024;
    let anyActive = false;
    for (let i = 0; i < SPEC_POINTS; i++) {
      const norm = i / (SPEC_POINTS - 1);
      const distCenter = Math.abs(norm - 0.5) * 2;
      let raw = 0;
      if (!audio.paused) {
        if (analyser && freqData) {
          const binIdx = Math.min(freqData.length - 1, Math.floor(1 + Math.pow(distCenter, 1.25) * 38));
          raw = freqData[binIdx] / 255;
        } else {
          // Smooth organic liquid-wave motion when running direct native audio on Android
          const env = 0.25 + 0.75 * Math.pow(Math.sin(norm * Math.PI), 0.75);
          const wave =
            0.34 +
            0.22 * Math.sin(norm * 10.5 - tSec * 1.9) +
            0.16 * Math.sin(norm * 19.0 + tSec * 2.8) +
            0.12 * Math.cos(norm * 6.0 - tSec * 1.1);
          raw = Math.max(0.08, Math.min(0.82, wave * env));
        }
      }
      const target = Math.pow(raw, 1.1);
      smoothedSpec[i] = target > smoothedSpec[i]
        ? smoothedSpec[i] * 0.38 + target * 0.62
        : smoothedSpec[i] * 0.82 + target * 0.18;
      if (smoothedSpec[i] > 0.008) anyActive = true;
    }

    if (state.focusMode) {
      renderWaveTimeline(focusCanvas, now, true);
    } else {
      renderWaveTimeline(barCanvas, now, false);
    }

    if (!audio.paused || anyActive) {
      rafId = requestAnimationFrame(frame);
    } else {
      rafId = null;
    }
  }

  rafId = requestAnimationFrame(frame);
}

function redrawStaticTimeline() {
  const now = performance.now();
  if (state.focusMode) {
    renderWaveTimeline(document.getElementById("focusWaveCanvas"), now, true);
  } else {
    renderWaveTimeline(document.getElementById("eqCanvas"), now, false);
  }
}

function fmtTime(sec) {
  if (!Number.isFinite(sec) || sec < 0) return "0:00";
  const m = Math.floor(sec / 60);
  const s = Math.floor(sec % 60).toString().padStart(2, "0");
  return `${m}:${s}`;
}

function showToast(msg, duration = 2600) {
  toastEl.textContent = msg;
  toastEl.classList.remove("hidden");
  clearTimeout(toastEl._timer);
  if (duration > 0) {
    toastEl._timer = setTimeout(() => toastEl.classList.add("hidden"), duration);
  }
}

function greeting() {
  const hr = new Date().getHours();
  if (hr < 12) return "Good morning";
  if (hr < 18) return "Good afternoon";
  return "Good evening";
}

function esc(str) {
  return String(str ?? "")
    .replaceAll("&", "&amp;")
    .replaceAll("<", "&lt;")
    .replaceAll(">", "&gt;")
    .replaceAll('"', "&quot;");
}

async function callBackend(cmd, args = {}) {
  if (!invoke) {
    throw new Error("Tauri backend not detected. Launch via GlassWave desktop app.");
  }
  return invoke(cmd, args);
}

function isCloudActive() {
  return Boolean(state.cloudMode && window.GlassWaveCloud?.isSignedIn());
}

function isLocalTrack(track) {
  return Boolean(
    track &&
    (track.platform === "local" || String(track.source_id || "").startsWith("local://"))
  );
}

function isTrackUnavailableHere(track) {
  if (!isLocalTrack(track)) return false;
  return state.localAvailability.get(track.source_id) === false;
}

async function refreshLocalAvailability(tracks) {
  if (!invoke || !Array.isArray(tracks) || !tracks.length) return;
  const localOnes = tracks.filter(isLocalTrack);
  if (!localOnes.length) return;
  const paths = localOnes.map((t) => t.local_path || t.source_id);
  try {
    const existsList = await callBackend("check_local_files_exist", { paths });
    localOnes.forEach((t, idx) => {
      state.localAvailability.set(t.source_id, Boolean(existsList[idx]));
    });
  } catch {
    // Ignore availability check failure
  }
}

function renderAccountUI() {
  const signedOutEl = document.getElementById("signedOutView");
  const signedInEl = document.getElementById("signedInView");
  if (!signedOutEl || !signedInEl) return;

  if (state.cloudUser) {
    signedOutEl.classList.add("hidden");
    signedInEl.classList.remove("hidden");
    const nameEl = document.getElementById("accountName");
    const subEl = document.getElementById("accountSub");
    const avatarEl = document.getElementById("accountAvatar");
    const fallbackEl = document.getElementById("accountAvatarFallback");
    const displayName = state.cloudUser.displayName || "GlassWave User";
    if (nameEl) nameEl.textContent = displayName;
    if (subEl) subEl.textContent = "Cloud Sync Live";
    if (state.cloudUser.photoURL && avatarEl && fallbackEl) {
      avatarEl.src = state.cloudUser.photoURL;
      avatarEl.classList.remove("hidden");
      fallbackEl.classList.add("hidden");
    } else if (avatarEl && fallbackEl) {
      avatarEl.classList.add("hidden");
      fallbackEl.classList.remove("hidden");
      fallbackEl.textContent = displayName.charAt(0).toUpperCase() || "G";
    }
  } else {
    signedInEl.classList.add("hidden");
    signedOutEl.classList.remove("hidden");
  }
}

const prefetchedIds = new Set();
let hoverPrefetchTimer = null;

function prefetchTrackSilent(track) {
  if (!track || !invoke) return;
  if (track.platform === "local" || String(track.source_id || "").startsWith("local://")) return;
  if (prefetchedIds.has(track.source_id)) return;
  prefetchedIds.add(track.source_id);
  callBackend("prefetch_track", { track }).catch(() => {
    prefetchedIds.delete(track.source_id);
  });
}

function scheduleHoverPrefetch(track) {
  clearTimeout(hoverPrefetchTimer);
  if (!track || prefetchedIds.has(track.source_id)) return;
  hoverPrefetchTimer = setTimeout(() => prefetchTrackSilent(track), 110);
}

function prefetchQueueNeighbors() {
  if (!state.queue.length || state.currentIndex < 0) return;
  const nextTrack = state.queue[state.currentIndex + 1];
  const prevTrack = state.queue[state.currentIndex - 1];
  if (nextTrack) prefetchTrackSilent(nextTrack);
  if (prevTrack) setTimeout(() => prefetchTrackSilent(prevTrack), 400);
}

async function playTrack(track, listContext = null) {
  if (isTrackUnavailableHere(track)) {
    showToast("This local file is stored on another device and isn't on this PC.", 3600);
    return;
  }
  if (Array.isArray(listContext) && listContext.length) {
    state.queue = [...listContext];
    state.currentIndex = state.queue.findIndex(t => t.source_id === track.source_id);
  } else {
    const idx = state.queue.findIndex(t => t.source_id === track.source_id);
    if (idx === -1) {
      state.queue.push(track);
      state.currentIndex = state.queue.length - 1;
    } else {
      state.currentIndex = idx;
    }
  }
  await startCurrentTrack();
}

let isSwitchingTrack = false;

async function startCurrentTrack() {
  const track = state.queue[state.currentIndex];
  if (!track) return;

  const myReq = ++playRequestId;
  isSwitchingTrack = true;
  cancelPendingSeek();
  clearFocusVideo();
  audio.pause();
  updateNowPlayingUI(track);
  loadLyrics(track);

  // Only show loading toast if resolving takes >220ms (instant switches stay completely silent)
  const loadingToastTimer = setTimeout(() => {
    if (myReq === playRequestId) showToast(`Loading "${track.title}"...`, 0);
  }, 220);

  try {
    const ready = await callBackend("prepare_track", { track });
    if (myReq !== playRequestId) {
      clearTimeout(loadingToastTimer);
      return;
    }
    initAudioVisualizer();
    isRecoveringAudio = false;
    resetAudioHealth(true);
    currentBaseStreamUrl = ready.stream_url;
    currentVideoUrl = ready.video_url || null;
    audio.src = ready.stream_url;
    await audio.play();
    isSwitchingTrack = false;
    clearTimeout(loadingToastTimer);
    if (myReq !== playRequestId) return;
    toastEl.classList.add("hidden");
    resetSmoothClock();
    resetAudioHealth(true);
    startAudioWatchdog();
    updatePlayButtons(true);
    startVisualizerLoop();
    startLyricLoop();
    updateFocusVideoPlayback();
    prefetchQueueNeighbors();
    if (isCloudActive()) {
      window.GlassWaveCloud.recordRecentTrack(track).catch((e) => {
        console.warn("Cloud recent sync skipped:", e);
      });
    } else {
      refreshHomeData();
    }
    if (state.drawerOpen && state.drawerTab === "queue") renderDrawer();
    renderMainView();
  } catch (err) {
    isSwitchingTrack = false;
    clearTimeout(loadingToastTimer);
    if (myReq !== playRequestId) return;
    showToast(`Playback failed: ${err}`, 4500);
    updatePlayButtons(false);
  }
}

function triggerCoverPop(id) {
  const el = document.getElementById(id);
  if (!el) return;
  el.classList.remove("cover-pop");
  void el.offsetWidth;
  el.classList.add("cover-pop");
}

function updateNowPlayingUI(track) {
  document.body.classList.add("has-track");
  document.getElementById("npTitle").textContent = track.title;
  document.getElementById("npArtist").textContent = track.artist;

  const badge = document.getElementById("npBadge");
  badge.textContent = track.platform;
  badge.className = `badge ${track.platform}`;

  const cover = document.getElementById("npCover");
  const fallback = document.getElementById("npCoverFallback");
  const npLabel = document.getElementById("npVinylLabelImg");
  if (track.thumbnail_url) {
    cover.src = track.thumbnail_url;
    cover.classList.remove("hidden");
    fallback.classList.add("hidden");
    if (npLabel) {
      npLabel.src = track.thumbnail_url;
      npLabel.classList.remove("hidden");
    }
    ambientBg.style.backgroundImage = `url("${track.thumbnail_url}")`;
  } else {
    cover.classList.add("hidden");
    fallback.classList.remove("hidden");
    npLabel?.classList.add("hidden");
    ambientBg.style.backgroundImage = "";
  }

  document.getElementById("npAddPlaylistBtn")?.classList.remove("hidden");
  document.getElementById("focusAddPlaylistBtn")?.classList.remove("hidden");

  document.getElementById("focusTitle").textContent = track.title;
  document.getElementById("focusArtist").textContent = track.artist;
  const fCover = document.getElementById("focusCover");
  const fFallback = document.getElementById("focusCoverFallback");
  const fLabel = document.getElementById("focusVinylLabelImg");
  if (track.thumbnail_url) {
    fCover.src = track.thumbnail_url;
    fCover.classList.remove("hidden");
    fFallback.classList.add("hidden");
    if (fLabel) {
      fLabel.src = track.thumbnail_url;
      fLabel.classList.remove("hidden");
    }
  } else {
    fCover.classList.add("hidden");
    fFallback.classList.remove("hidden");
    fLabel?.classList.add("hidden");
  }

  triggerCoverPop("npVinylStage");
  triggerCoverPop("focusVinylStage");
  updateMediaSessionMetadata(track);
}

function syncAndroidNativeMedia(forceMetadata = false) {
  const bridge = window.GlassWaveAndroid;
  if (!bridge) return;
  const track = state.queue[state.currentIndex];
  const playing = !audio.paused && !audio.ended;
  const posMs = Number.isFinite(audio.currentTime) ? Math.max(0, Math.round(audio.currentTime * 1000)) : 0;
  const durSecs = Number.isFinite(audio.duration) && audio.duration > 0
    ? audio.duration
    : (Number(track?.duration_secs) || 0);
  const durMs = Math.max(0, Math.round(durSecs * 1000));
  try {
    if (forceMetadata && track && typeof bridge.updateTrack === "function") {
      bridge.updateTrack(
        String(track.title || "GlassWave"),
        String(track.artist || ""),
        String(track.thumbnail_url || ""),
        Boolean(playing),
        durMs,
        posMs
      );
    } else if (typeof bridge.updateState === "function") {
      bridge.updateState(Boolean(playing), posMs, durMs);
    }
  } catch {}
}

window.__glasswaveNativeMediaAction = (action) => {
  if (!action) return;
  if (action === "play") {
    if (audio.paused) document.getElementById("playPauseBtn")?.click();
  } else if (action === "pause") {
    if (!audio.paused) document.getElementById("playPauseBtn")?.click();
  } else if (action === "toggle") {
    document.getElementById("playPauseBtn")?.click();
  } else if (action === "next") {
    document.getElementById("nextBtn")?.click();
  } else if (action === "prev") {
    document.getElementById("prevBtn")?.click();
  } else if (typeof action === "string" && action.startsWith("seek:")) {
    const secs = Number(action.slice(5));
    if (Number.isFinite(secs) && Number.isFinite(audio.duration) && audio.duration > 0) {
      commitSeek(secs);
    }
  }
};

function updateMediaSessionMetadata(track) {
  if (!track) return;
  syncAndroidNativeMedia(true);
  if (!("mediaSession" in navigator)) return;
  try {
    const artwork = track.thumbnail_url
      ? [{ src: track.thumbnail_url, sizes: "512x512", type: "image/jpeg" }]
      : [];
    navigator.mediaSession.metadata = new MediaMetadata({
      title: track.title || "GlassWave",
      artist: track.artist || "",
      album: "GlassWave",
      artwork,
    });
  } catch {}
}

function updatePlayButtons(isPlaying) {
  const playing = Boolean(isPlaying);
  document.body.classList.toggle("is-playing", playing);
  document.getElementById("playIcon").classList.toggle("hidden", playing);
  document.getElementById("pauseIcon").classList.toggle("hidden", !playing);
  document.getElementById("focusPlayIcon")?.classList.toggle("hidden", playing);
  document.getElementById("focusPauseIcon")?.classList.toggle("hidden", !playing);
  syncAndroidNativeMedia(false);
  if ("mediaSession" in navigator) {
    try {
      navigator.mediaSession.playbackState = playing ? "playing" : "paused";
    } catch {}
  }
}

async function loadLyrics(track) {
  state.lyrics = [];
  state.activeLyricIdx = -1;
  lyricScroll.focus.initialized = false;
  lyricScroll.focus.target = null;
  lyricScroll.drawer.initialized = false;
  lyricScroll.drawer.target = null;
  if (state.drawerOpen && state.drawerTab === "lyrics") renderDrawer();
  renderFocusLyrics();
  try {
    state.lyrics = await callBackend("get_lyrics", {
      sourceId: track.source_id,
      artist: track.artist,
      title: track.title,
    });
    if (state.drawerOpen && state.drawerTab === "lyrics") renderDrawer();
    renderFocusLyrics();
    syncActiveLyric(audio.currentTime || 0, true);
    startLyricLoop();
  } catch {
    state.lyrics = [];
    renderFocusLyrics();
  }
}

function renderFocusLyrics() {
  const list = document.getElementById("focusLyricsList");
  if (!list) return;
  bindManualLyricScroll(list, "focus");
  list.innerHTML = "";
  const hasTimed = state.lyrics.some(l => l.time_secs !== null);
  list.classList.toggle("plain-lyrics", state.lyrics.length > 0 && !hasTimed);
  if (!state.lyrics.length) {
    list.innerHTML = `<p class="focus-lyrics-empty">No synced lyrics available for this track.</p>`;
    return;
  }
  state.lyrics.forEach((line, idx) => {
    const p = document.createElement("p");
    p.className = "focus-lyric-line";
    if (idx === state.activeLyricIdx) p.classList.add("active");
    else if (state.activeLyricIdx >= 0 && idx < state.activeLyricIdx) p.classList.add("past");
    else if (Math.abs(idx - state.activeLyricIdx) === 1) p.classList.add("near");
    else if (Math.abs(idx - state.activeLyricIdx) === 2) p.classList.add("near-2");
    p.dataset.idx = idx;
    p.textContent = line.text;
    if (line.time_secs !== null) {
      p.onclick = () => {
        if (Number.isFinite(audio.duration)) {
          lyricScroll.focus.manualUntil = 0;
          commitSeek(line.time_secs);
        }
      };
    }
    list.append(p);
  });
  if (state.focusMode && state.activeLyricIdx >= 0) {
    const activeEl = list.querySelector(`.focus-lyric-line[data-idx="${state.activeLyricIdx}"]`);
    if (activeEl) setLyricScrollTarget("focus", list, activeEl, true);
  }
}

async function loadPlaylists() {
  if (isCloudActive()) {
    renderPlaylistsSidebar();
    return;
  }
  try {
    state.playlists = await callBackend("list_playlists");
  } catch {
    state.playlists = [];
  }
  renderPlaylistsSidebar();
}

async function refreshHomeData() {
  if (isCloudActive()) {
    return;
  }
  try {
    state.recentTracks = await callBackend("list_recent_tracks");
    await refreshLocalAvailability(state.recentTracks);
  } catch {
    state.recentTracks = [];
  }
}

function renderPlaylistsSidebar() {
  playlistList.innerHTML = "";
  if (!state.playlists.length) {
    playlistList.innerHTML = `<div class="playlist-sub" style="padding:8px;">Click + to create your first playlist.</div>`;
    return;
  }
  for (const pl of state.playlists) {
    const row = document.createElement("div");
    row.className = "playlist-row" + (state.view === "playlist" && String(state.activePlaylistId) === String(pl.id) ? " active" : "");
    row.innerHTML = `
      <div class="playlist-thumb">${pl.cover_url ? `<img src="${esc(pl.cover_url)}" alt="" />` : "♫"}</div>
      <div class="playlist-info">
        <div class="playlist-name">${esc(pl.name)}</div>
        <div class="playlist-sub">Playlist · ${pl.track_count} songs</div>
      </div>`;
    row.onclick = () => openPlaylist(pl.id);
    playlistList.append(row);
  }
}

async function openPlaylist(id) {
  state.view = "playlist";
  state.activePlaylistId = id;
  updateNavHighlight();
  renderPlaylistsSidebar();
  if (isCloudActive()) {
    state.playlistTracks = [];
    renderMainView();
    window.GlassWaveCloud.subscribePlaylistTracks(String(id));
    return;
  }
  const tracks = await callBackend("get_playlist_tracks", { playlistId: id });
  state.playlistTracks = tracks;
  await refreshLocalAvailability(tracks);
  renderMainView();
}

function updateNavHighlight() {
  document.querySelectorAll(".nav-btn").forEach(btn => {
    btn.classList.toggle("active", btn.dataset.view === state.view);
  });
}

function renderMainView() {
  if (state.view === "home") renderHome();
  else if (state.view === "search") renderSearch();
  else if (state.view === "local") renderLocal();
  else if (state.view === "playlist") renderPlaylistView();
}

// ============================================================
// ADD-TO-PLAYLIST PICKER MODAL & IN-PLAYLIST SONG ADDER
// ============================================================
let pickerTrack = null;
const playlistAdderState = {
  open: false,
  playlistId: null,
  query: "",
  platform: null,
  results: [],
  loading: false,
  reqId: 0,
  debounce: null,
};

function setPickerStatus(msg = "") {
  const el = document.getElementById("pickerStatus");
  if (!el) return;
  if (!msg) {
    el.textContent = "";
    el.classList.add("hidden");
  } else {
    el.textContent = msg;
    el.classList.remove("hidden");
  }
}

async function addTrackToPlaylistById(playlistId, playlistName, track) {
  if (!track) return { ok: false, duplicate: false, error: "No track selected" };
  try {
    if (isCloudActive()) {
      const res = await window.GlassWaveCloud.addTrackToPlaylist(playlistId, track);
      showToast(res?.duplicate ? `Already in "${playlistName}"` : `Saved to "${playlistName}"`);
      return { ok: true, duplicate: Boolean(res?.duplicate) };
    } else {
      await callBackend("add_track_to_playlist", { playlistId, track });
      await loadPlaylists();
      if (state.view === "playlist" && String(state.activePlaylistId) === String(playlistId)) {
        const tracks = await callBackend("get_playlist_tracks", { playlistId });
        state.playlistTracks = tracks;
        await refreshLocalAvailability(tracks);
        renderPlaylistView();
      }
      showToast(`Saved to "${playlistName}"`);
      return { ok: true, duplicate: false };
    }
  } catch (err) {
    const errMsg = String(err?.message || err);
    console.error("Add to playlist failed:", err);
    showToast(errMsg, 4000);
    return { ok: false, duplicate: false, error: errMsg };
  }
}

function closePlaylistPicker() {
  pickerTrack = null;
  setPickerStatus("");
  document.getElementById("playlistPickerModal")?.classList.add("hidden");
  const input = document.getElementById("pickerNewPlaylistInput");
  if (input) input.value = "";
}

function renderPlaylistPickerList() {
  const listEl = document.getElementById("pickerPlaylistList");
  if (!listEl) return;
  listEl.innerHTML = "";

  if (!state.playlists.length) {
    listEl.innerHTML = `<p style="color:var(--muted); font-size:0.84rem; margin:6px 4px;">No playlists yet — type a name above and click <strong>Create &amp; Add</strong>.</p>`;
    return;
  }

  for (const pl of state.playlists) {
    const btn = document.createElement("button");
    btn.type = "button";
    btn.className = "picker-playlist-row";
    btn.innerHTML = `
      <div class="playlist-thumb">${pl.cover_url ? `<img src="${esc(pl.cover_url)}" alt="" />` : "♫"}</div>
      <div class="playlist-info">
        <div class="playlist-name">${esc(pl.name)}</div>
        <div class="playlist-sub">${pl.track_count} songs</div>
      </div>
      <span class="picker-playlist-action">+ Add</span>`;
    btn.onclick = async () => {
      if (!pickerTrack) return;
      const trackToAdd = pickerTrack;
      const badge = btn.querySelector(".picker-playlist-action");
      setPickerStatus("");
      btn.disabled = true;
      if (badge) badge.textContent = "Adding...";
      const res = await addTrackToPlaylistById(pl.id, pl.name, trackToAdd);
      btn.disabled = false;
      if (res.ok) {
        if (badge) badge.textContent = "Added ✓";
        closePlaylistPicker();
      } else {
        if (badge) badge.textContent = "+ Add";
        if (res.error) setPickerStatus(res.error);
      }
    };
    listEl.append(btn);
  }
}

function openPlaylistPicker(track) {
  if (!track) {
    showToast("Play or pick a track first.", 2200);
    return;
  }
  pickerTrack = track;
  setPickerStatus("");
  const modal = document.getElementById("playlistPickerModal");
  const preview = document.getElementById("pickerTrackPreview");
  if (!modal || !preview) return;

  preview.innerHTML = `
    <div class="picker-track-thumb">${track.thumbnail_url ? `<img src="${esc(track.thumbnail_url)}" alt="" />` : "♫"}</div>
    <div class="picker-track-info">
      <div class="picker-track-title">${esc(track.title)}</div>
      <div class="picker-track-artist">${esc(track.artist)}</div>
    </div>
    <span class="badge ${esc(track.platform)}">${esc(track.platform)}</span>`;

  renderPlaylistPickerList();
  modal.classList.remove("hidden");

  const input = document.getElementById("pickerNewPlaylistInput");
  if (input && !state.playlists.length) {
    setTimeout(() => input.focus(), 40);
  }
}

(function bindPlaylistPickerModal() {
  const modal = document.getElementById("playlistPickerModal");
  const closeBtn = document.getElementById("closePickerModalBtn");
  const createBtn = document.getElementById("pickerCreateAndAddBtn");
  const input = document.getElementById("pickerNewPlaylistInput");

  closeBtn?.addEventListener("click", closePlaylistPicker);
  modal?.addEventListener("click", (e) => {
    if (e.target === modal) closePlaylistPicker();
  });

  const handleCreateAndAdd = async () => {
    if (!pickerTrack || !input) return;
    const name = input.value.trim();
    if (!name) {
      input.focus();
      return;
    }
    const trackToAdd = pickerTrack;
    createBtn.disabled = true;
    try {
      let pl;
      if (isCloudActive()) {
        pl = await window.GlassWaveCloud.createPlaylist(name);
      } else {
        pl = await callBackend("create_playlist", { name });
        await loadPlaylists();
      }
      setPickerStatus("");
      const res = await addTrackToPlaylistById(pl.id, pl.name, trackToAdd);
      if (res.ok) closePlaylistPicker();
      else if (res.error) setPickerStatus(res.error);
    } catch (err) {
      const msg = String(err?.message || err);
      setPickerStatus(msg);
      showToast(msg, 3500);
    } finally {
      createBtn.disabled = false;
    }
  };

  createBtn?.addEventListener("click", handleCreateAndAdd);
  input?.addEventListener("keydown", (e) => {
    if (e.key === "Enter") handleCreateAndAdd();
    else if (e.key === "Escape") closePlaylistPicker();
  });

  document.getElementById("npAddPlaylistBtn")?.addEventListener("click", (e) => {
    e.stopPropagation();
    const current = state.queue[state.currentIndex];
    openPlaylistPicker(current);
  });

  document.getElementById("focusAddPlaylistBtn")?.addEventListener("click", (e) => {
    e.stopPropagation();
    const current = state.queue[state.currentIndex];
    openPlaylistPicker(current);
  });
})();

function renderPlaylistAdderResults(pl) {
  const container = document.getElementById("playlistAdderResults");
  if (!container) return;
  container.innerHTML = "";

  if (playlistAdderState.loading) {
    container.innerHTML = `<p style="color:var(--muted); font-size:0.84rem; margin:6px 4px;">Searching...</p>`;
    return;
  }

  if (!playlistAdderState.query.trim()) {
    container.innerHTML = `<p style="color:var(--muted); font-size:0.84rem; margin:6px 4px;">Type a song name, artist, or paste a link to add music straight to <strong>${esc(pl.name)}</strong>.</p>`;
    return;
  }

  if (!playlistAdderState.results.length) {
    container.innerHTML = `<p style="color:var(--muted); font-size:0.84rem; margin:6px 4px;">No matching tracks found.</p>`;
    return;
  }

  const existingIds = new Set((state.playlistTracks || []).map((t) => t.source_id));

  for (const track of playlistAdderState.results) {
    const alreadyAdded = existingIds.has(track.source_id);
    const row = document.createElement("div");
    row.className = "adder-result-row";
    row.innerHTML = `
      <div class="track-thumb">${track.thumbnail_url ? `<img src="${esc(track.thumbnail_url)}" alt="" />` : "♫"}</div>
      <div class="adder-result-meta">
        <div class="track-title">${esc(track.title)}</div>
        <div class="track-artist">${esc(track.artist)}</div>
      </div>
      <span class="badge ${esc(track.platform)}">${esc(track.platform)}</span>
      <button type="button" class="pill-btn ${alreadyAdded ? "added" : "accent"}">${alreadyAdded ? "Added ✓" : "+ Add"}</button>`;

    row.querySelector(".track-thumb").onclick = () => playTrack(track, playlistAdderState.results);
    row.querySelector(".adder-result-meta").onclick = () => playTrack(track, playlistAdderState.results);

    const addBtn = row.querySelector("button");
    if (alreadyAdded) {
      addBtn.disabled = true;
    } else {
      addBtn.onclick = async (e) => {
        e.stopPropagation();
        addBtn.disabled = true;
        addBtn.textContent = "Adding...";
        const res = await addTrackToPlaylistById(pl.id, pl.name, track);
        if (res.ok) {
          addBtn.className = "pill-btn added";
          addBtn.textContent = "Added ✓";
        } else {
          addBtn.disabled = false;
          addBtn.textContent = "+ Add";
        }
      };
    }

    container.append(row);
  }
}

async function runPlaylistAdderSearch(pl) {
  const q = playlistAdderState.query.trim();
  const myId = ++playlistAdderState.reqId;
  if (!q) {
    playlistAdderState.loading = false;
    playlistAdderState.results = [];
    renderPlaylistAdderResults(pl);
    return;
  }

  playlistAdderState.loading = true;
  renderPlaylistAdderResults(pl);

  const platform = playlistAdderState.platform || (isCloudActive() ? "youtube" : "all");
  try {
    const results = await callBackend("search_tracks", { query: q, platform });
    if (myId !== playlistAdderState.reqId) return;
    playlistAdderState.loading = false;
    playlistAdderState.results = results;
    renderPlaylistAdderResults(pl);
  } catch (err) {
    if (myId !== playlistAdderState.reqId) return;
    playlistAdderState.loading = false;
    playlistAdderState.results = [];
    renderPlaylistAdderResults(pl);
    showToast(`Search error: ${err}`, 3200);
  }
}

function buildPlaylistAdderPanel(pl) {
  const panel = document.createElement("div");
  panel.id = "playlistAdderPanel";
  panel.className = "playlist-adder-panel";
  const currentPlat = playlistAdderState.platform || (isCloudActive() ? "youtube" : "all");
  playlistAdderState.platform = currentPlat;

  panel.innerHTML = `
    <div class="playlist-adder-top">
      <h3 class="playlist-adder-heading">Add songs to "${esc(pl.name)}"</h3>
      <button id="closePlaylistAdderBtn" class="icon-btn" type="button" title="Close">✕</button>
    </div>
    <div class="playlist-adder-controls">
      <input id="playlistAdderInput" class="playlist-adder-input" type="text" placeholder="Search YouTube, local files, or paste a song URL..." value="${esc(playlistAdderState.query)}" />
      <select id="playlistAdderPlatform" class="playlist-adder-select" title="Source">
        <option value="youtube"${currentPlat === "youtube" ? " selected" : ""}>YouTube</option>
        <option value="all"${currentPlat === "all" ? " selected" : ""}>All</option>
        <option value="local"${currentPlat === "local" ? " selected" : ""}>Local Files</option>
        <option value="soundcloud"${currentPlat === "soundcloud" ? " selected" : ""}>SoundCloud</option>
        <option value="bandcamp"${currentPlat === "bandcamp" ? " selected" : ""}>Bandcamp</option>
      </select>
    </div>
    <div id="playlistAdderResults" class="playlist-adder-results"></div>`;

  const input = panel.querySelector("#playlistAdderInput");
  const select = panel.querySelector("#playlistAdderPlatform");
  const closeBtn = panel.querySelector("#closePlaylistAdderBtn");

  closeBtn.onclick = () => {
    playlistAdderState.open = false;
    renderPlaylistView();
  };

  input.addEventListener("input", () => {
    playlistAdderState.query = input.value;
    clearTimeout(playlistAdderState.debounce);
    const q = input.value.trim();
    if (!q) {
      runPlaylistAdderSearch(pl);
      return;
    }
    const isUrl = q.startsWith("http://") || q.startsWith("https://");
    if (!isUrl && q.length < 2 && select.value !== "local") return;
    playlistAdderState.debounce = setTimeout(() => runPlaylistAdderSearch(pl), select.value === "local" ? 120 : 280);
  });

  input.addEventListener("keydown", (e) => {
    if (e.key === "Enter") {
      clearTimeout(playlistAdderState.debounce);
      playlistAdderState.query = input.value;
      runPlaylistAdderSearch(pl);
    }
  });

  select.addEventListener("change", () => {
    playlistAdderState.platform = select.value;
    if (playlistAdderState.query.trim() || select.value === "local") {
      runPlaylistAdderSearch(pl);
    }
  });

  setTimeout(() => renderPlaylistAdderResults(pl), 0);
  return panel;
}

function renderHome() {
  contentArea.innerHTML = `<h1 class="section-heading">${greeting()}</h1>`;
  if (!state.recentTracks.length) {
    const empty = document.createElement("div");
    empty.innerHTML = `
      <p style="color:var(--muted); max-width:520px; line-height:1.6;">
        Search any song across <strong>YouTube</strong>, <strong>SoundCloud</strong>, and <strong>Bandcamp</strong> in the bar above, paste a direct URL, or import a local music folder. Everything caches locally for instant replay and offline listening.
      </p>`;
    contentArea.append(empty);
    return;
  }

  const sub = document.createElement("h2");
  sub.className = "sub-heading";
  sub.textContent = "Recently Played";
  contentArea.append(sub);

  const grid = document.createElement("div");
  grid.className = "card-grid";
  for (const track of state.recentTracks) {
    const unavailable = isTrackUnavailableHere(track);
    const card = document.createElement("div");
    card.className = "music-card" + (unavailable ? " unavailable" : "");
    card.innerHTML = `
      <div class="card-art-wrap">
        ${track.thumbnail_url ? `<img src="${esc(track.thumbnail_url)}" alt="" />` : "♫"}
        ${!unavailable ? `<button class="card-add-pl-btn" type="button" title="Add to playlist"><svg viewBox="0 0 24 24" width="16" height="16" fill="none" stroke="currentColor" stroke-width="2.4"><path d="M12 5v14M5 12h14"/></svg></button>` : ""}
        <button class="card-play-fab" title="${unavailable ? "Local file on another device" : "Play"}">
          <svg viewBox="0 0 24 24" width="20" height="20" fill="currentColor"><path d="M8 5v14l11-7z"/></svg>
        </button>
      </div>
      <div class="card-title">${esc(track.title)}</div>
      <div class="card-sub">${esc(unavailable ? `${track.artist} · Other device` : track.artist)}</div>`;
    if (!unavailable) {
      card.onmouseenter = () => scheduleHoverPrefetch(track);
      card.onmouseleave = () => clearTimeout(hoverPrefetchTimer);
      card.querySelector(".card-add-pl-btn")?.addEventListener("click", (e) => {
        e.stopPropagation();
        openPlaylistPicker(track);
      });
    }
    card.onclick = () => playTrack(track, state.recentTracks);
    grid.append(card);
  }
  contentArea.append(grid);
}

function renderSearch() {
  const statusTag = state.isSearching
    ? `<span style="font-size:0.85rem; font-weight:500; color:var(--muted); margin-left:10px;">Searching…</span>`
    : "";
  contentArea.innerHTML = `<h1 class="section-heading">Search Results${statusTag}</h1>`;
  if (!state.searchResults.length) {
    const msg = state.isSearching
      ? "Looking up tracks..."
      : "Start typing a song, artist, or paste any YouTube / SoundCloud / Bandcamp link above.";
    contentArea.innerHTML += `<p style="color:var(--muted);">${msg}</p>`;
    return;
  }
  contentArea.append(buildTrackTable(state.searchResults, null));
}

function renderLocal() {
  contentArea.innerHTML = `
    <div style="display:flex; align-items:center; justify-content:space-between; margin-bottom:16px;">
      <h1 class="section-heading" style="margin:0;">Local Files</h1>
      <button id="scanFolderBtn" class="pill-btn accent">+ Add Music Folder</button>
    </div>`;
  document.getElementById("scanFolderBtn").onclick = async () => {
    try {
      showToast("Scanning folder...", 0);
      state.localTracks = await callBackend("pick_and_scan_local_folder");
      showToast(`Indexed ${state.localTracks.length} local track(s)`);
      renderLocal();
    } catch (err) {
      showToast(`Folder scan error: ${err}`, 3500);
    }
  };
  if (!state.localTracks.length) {
    contentArea.innerHTML += `<p style="color:var(--muted);">No local tracks indexed yet. Click <strong>+ Add Music Folder</strong> to import MP3, FLAC, M4A, OGG, or WAV files.</p>`;
    return;
  }
  contentArea.append(buildTrackTable(state.localTracks, null));
}

function renderPlaylistView() {
  const pl = state.playlists.find(p => String(p.id) === String(state.activePlaylistId));
  if (!pl) {
    playlistAdderState.open = false;
    state.view = "home";
    renderHome();
    redrawStaticTimeline();
    return;
  }

  if (String(playlistAdderState.playlistId) !== String(pl.id)) {
    playlistAdderState.playlistId = String(pl.id);
    playlistAdderState.open = false;
    playlistAdderState.query = "";
    playlistAdderState.results = [];
    playlistAdderState.loading = false;
  }

  const tracks = state.playlistTracks || [];
  const countLabel = tracks.length || pl.track_count || 0;

  // Preserve open inline adder DOM so live Firestore updates never interrupt typing
  const existingAdder =
    playlistAdderState.open ? document.getElementById("playlistAdderPanel") : null;
  if (existingAdder && existingAdder.parentElement) {
    existingAdder.remove();
  }

  contentArea.innerHTML = `
    <div class="playlist-hero">
      <div class="hero-art">${pl.cover_url ? `<img src="${esc(pl.cover_url)}" alt="" />` : "♫"}</div>
      <div>
        <div class="hero-kicker">${isCloudActive() ? "Synced Playlist" : "Playlist"}</div>
        <h1 class="hero-title">${esc(pl.name)}</h1>
        <div style="color:var(--muted); font-size:0.86rem;">${countLabel} songs</div>
      </div>
    </div>
    <div class="hero-actions">
      <button id="playAllBtn" class="pill-btn accent">Play All</button>
      <button id="addSongsToPlBtn" class="pill-btn">${playlistAdderState.open ? "Done Adding" : "+ Add Songs"}</button>
      <button id="renamePlBtn" class="pill-btn">Rename</button>
      <div id="renamePlBox" class="rename-playlist-box hidden">
        <input id="renamePlInput" type="text" maxlength="80" value="${esc(pl.name)}" />
        <button id="saveRenamePlBtn" class="pill-btn accent">Save</button>
        <button id="cancelRenamePlBtn" class="pill-btn">Cancel</button>
      </div>
      <button id="deletePlBtn" class="pill-btn">Delete Playlist</button>
    </div>`;

  document.getElementById("playAllBtn").onclick = () => {
    const playable = tracks.filter(t => !isTrackUnavailableHere(t));
    if (playable.length) playTrack(playable[0], playable);
    else if (tracks.length) showToast("Tracks in this playlist are local to another device.", 3200);
  };

  document.getElementById("addSongsToPlBtn").onclick = () => {
    playlistAdderState.open = !playlistAdderState.open;
    renderPlaylistView();
    if (playlistAdderState.open) {
      setTimeout(() => document.getElementById("playlistAdderInput")?.focus(), 20);
    }
  };

  const renameBtn = document.getElementById("renamePlBtn");
  const renameBox = document.getElementById("renamePlBox");
  const renameInput = document.getElementById("renamePlInput");
  const submitRename = async () => {
    const nextName = renameInput.value.trim();
    if (!nextName || nextName === pl.name) {
      renameBox.classList.add("hidden");
      renameBtn.classList.remove("hidden");
      return;
    }
    try {
      if (isCloudActive()) {
        await window.GlassWaveCloud.renamePlaylist(pl.id, nextName);
      } else {
        await callBackend("rename_playlist", { playlistId: pl.id, name: nextName });
        await loadPlaylists();
        renderPlaylistView();
      }
      showToast(`Renamed playlist to "${nextName}"`);
    } catch (err) {
      showToast(`Rename failed: ${err?.message || err}`, 3500);
    }
  };
  renameBtn.onclick = () => {
    renameBtn.classList.add("hidden");
    renameBox.classList.remove("hidden");
    renameInput.focus();
    renameInput.select();
  };
  document.getElementById("saveRenamePlBtn").onclick = submitRename;
  document.getElementById("cancelRenamePlBtn").onclick = () => {
    renameInput.value = pl.name;
    renameBox.classList.add("hidden");
    renameBtn.classList.remove("hidden");
  };
  renameInput.onkeydown = (e) => {
    if (e.key === "Enter") submitRename();
    else if (e.key === "Escape") document.getElementById("cancelRenamePlBtn").click();
  };

  document.getElementById("deletePlBtn").onclick = async () => {
    try {
      playlistAdderState.open = false;
      if (isCloudActive()) {
        window.GlassWaveCloud.unsubscribePlaylistTracks();
        await window.GlassWaveCloud.deletePlaylist(pl.id);
      } else {
        await callBackend("delete_playlist", { playlistId: pl.id });
        await loadPlaylists();
      }
      state.activePlaylistId = null;
      state.playlistTracks = [];
      state.view = "home";
      renderHome();
      showToast(`Deleted "${pl.name}"`);
    } catch (err) {
      showToast(`Delete failed: ${err?.message || err}`, 3500);
    }
  };

  if (playlistAdderState.open) {
    if (existingAdder) {
      const heading = existingAdder.querySelector(".playlist-adder-heading");
      if (heading) heading.textContent = `Add songs to "${pl.name}"`;
      contentArea.append(existingAdder);
      renderPlaylistAdderResults(pl);
    } else {
      contentArea.append(buildPlaylistAdderPanel(pl));
    }
  }

  if (tracks.length) {
    contentArea.append(buildTrackTable(tracks, pl.id));
  } else {
    const emptyP = document.createElement("p");
    emptyP.style.color = "var(--muted)";
    emptyP.innerHTML = `This playlist is empty. Click <strong>+ Add Songs</strong> above or click <strong>+ Playlist</strong> on any track.`;
    contentArea.append(emptyP);
  }
}

function buildTrackTable(tracks, playlistId) {
  const table = document.createElement("div");
  table.className = "track-table";
  const playingId = state.queue[state.currentIndex]?.source_id;

  tracks.forEach((track, i) => {
    const unavailable = isTrackUnavailableHere(track);
    const row = document.createElement("div");
    row.className =
      "track-row" +
      (track.source_id === playingId ? " playing" : "") +
      (unavailable ? " unavailable" : "");
    const badgeHtml = unavailable
      ? `<span class="badge other-device" title="Local file stored on another device">Other PC</span>`
      : `<span class="badge ${esc(track.platform)}">${esc(track.platform)}</span>`;
    row.innerHTML = `
      <div class="track-num">${i + 1}</div>
      <div class="track-thumb">${track.thumbnail_url ? `<img src="${esc(track.thumbnail_url)}" alt="" />` : "♫"}</div>
      <div class="track-meta">
        <div class="track-title">${esc(track.title)}</div>
        <div class="track-artist">${esc(track.artist)}</div>
      </div>
      <div>${badgeHtml}</div>
      <div class="track-dur">${track.duration_secs ? fmtTime(track.duration_secs) : "—"}</div>
      <div class="row-actions"></div>`;

    if (!unavailable) {
      row.onmouseenter = () => scheduleHoverPrefetch(track);
      row.onmouseleave = () => clearTimeout(hoverPrefetchTimer);
    }
    row.querySelector(".track-thumb").onclick = () => playTrack(track, tracks);
    row.querySelector(".track-meta").onclick = () => playTrack(track, tracks);

    const actions = row.querySelector(".row-actions");
    if (!unavailable) {
      const qBtn = document.createElement("button");
      qBtn.className = "pill-btn";
      qBtn.textContent = "+ Queue";
      qBtn.onclick = (e) => {
        e.stopPropagation();
        state.queue.push(track);
        showToast(`Added "${track.title}" to queue`);
        if (state.drawerOpen && state.drawerTab === "queue") renderDrawer();
      };
      actions.append(qBtn);
    }

    if (!unavailable) {
      const addBtn = document.createElement("button");
      addBtn.className = "pill-btn";
      addBtn.textContent = "+ Playlist";
      addBtn.onclick = (e) => {
        e.stopPropagation();
        openPlaylistPicker(track);
      };
      actions.append(addBtn);
    }

    if (playlistId !== null) {
      const rmBtn = document.createElement("button");
      rmBtn.className = "pill-btn";
      rmBtn.textContent = "Remove";
      rmBtn.onclick = async (e) => {
        e.stopPropagation();
        try {
          if (isCloudActive()) {
            await window.GlassWaveCloud.removeTrackFromPlaylist(playlistId, track.source_id);
          } else {
            await callBackend("remove_track_from_playlist", { playlistId, sourceId: track.source_id });
            await loadPlaylists();
            await openPlaylist(playlistId);
          }
        } catch (err) {
          showToast(`Remove failed: ${err?.message || err}`, 3500);
        }
      };
      actions.append(rmBtn);
    }

    table.append(row);
  });

  return table;
}

function toggleDrawer(tab) {
  if (state.drawerOpen && state.drawerTab === tab) {
    state.drawerOpen = false;
  } else {
    state.drawerOpen = true;
    state.drawerTab = tab;
  }
  sideDrawer.classList.toggle("hidden", !state.drawerOpen);
  if (window.innerWidth <= 820) {
    document.body.classList.toggle("mobile-drawer-open", state.drawerOpen);
    if (state.drawerOpen) {
      document.body.classList.remove("mobile-nav-open");
    }
  }
  document.getElementById("lyricsToggleBtn").classList.toggle("active", state.drawerOpen && state.drawerTab === "lyrics");
  document.getElementById("queueToggleBtn").classList.toggle("active", state.drawerOpen && state.drawerTab === "queue");
  document.querySelectorAll(".drawer-tab").forEach(t => t.classList.toggle("active", t.dataset.drawer === state.drawerTab));
  if (state.drawerOpen) renderDrawer();
}

function renderDrawer() {
  drawerBody.innerHTML = "";
  const isLyricsTab = state.drawerTab === "lyrics";
  drawerBody.classList.toggle("lyrics-mode", isLyricsTab);
  if (isLyricsTab) {
    bindManualLyricScroll(drawerBody, "drawer");
    const hasTimed = state.lyrics.some(l => l.time_secs !== null);
    drawerBody.classList.toggle("plain-lyrics", state.lyrics.length > 0 && !hasTimed);
    if (!state.lyrics.length) {
      drawerBody.innerHTML = `<p style="color:var(--muted);">No synced lyrics found for this track yet.</p>`;
      return;
    }
    state.lyrics.forEach((line, idx) => {
      const p = document.createElement("p");
      p.className = "lyric-line";
      if (idx === state.activeLyricIdx) p.classList.add("active");
      else if (state.activeLyricIdx >= 0 && idx < state.activeLyricIdx) p.classList.add("past");
      else if (Math.abs(idx - state.activeLyricIdx) === 1) p.classList.add("near");
      p.dataset.idx = idx;
      p.textContent = line.text;
      if (line.time_secs !== null) {
        p.onclick = () => {
          if (Number.isFinite(audio.duration)) {
            lyricScroll.drawer.manualUntil = 0;
            commitSeek(line.time_secs);
          }
        };
      }
      drawerBody.append(p);
    });
    if (state.drawerOpen && state.activeLyricIdx >= 0) {
      const activeEl = drawerBody.querySelector(`.lyric-line[data-idx="${state.activeLyricIdx}"]`);
      if (activeEl) setLyricScrollTarget("drawer", drawerBody, activeEl, true);
    }
    startLyricLoop();
  } else {
    drawerBody.classList.remove("plain-lyrics");
    if (!state.queue.length) {
      drawerBody.innerHTML = `<p style="color:var(--muted);">Queue is empty.</p>`;
      return;
    }
    state.queue.forEach((t, idx) => {
      const item = document.createElement("div");
      item.className = "playlist-row" + (idx === state.currentIndex ? " active" : "");
      item.innerHTML = `
        <div class="playlist-thumb">${t.thumbnail_url ? `<img src="${esc(t.thumbnail_url)}" alt="" />` : "♫"}</div>
        <div class="playlist-info">
          <div class="playlist-name">${esc(t.title)}</div>
          <div class="playlist-sub">${esc(t.artist)}</div>
        </div>
        <button class="queue-add-pl-btn" type="button" title="Add to playlist">+</button>`;
      item.querySelector(".queue-add-pl-btn")?.addEventListener("click", (e) => {
        e.stopPropagation();
        openPlaylistPicker(t);
      });
      item.onmouseenter = () => scheduleHoverPrefetch(t);
      item.onmouseleave = () => clearTimeout(hoverPrefetchTimer);
      item.onclick = () => {
        state.currentIndex = idx;
        startCurrentTrack();
      };
      drawerBody.append(item);
    });
  }
}

function syncActiveLyric(posSecs, instantScroll = false) {
  if (!state.lyrics.length) return;
  let active = -1;
  for (let i = 0; i < state.lyrics.length; i++) {
    const t = state.lyrics[i].time_secs;
    if (t !== null && t <= posSecs + 0.08) active = i;
    else if (t !== null) break;
  }

  if (active !== state.activeLyricIdx) {
    state.activeLyricIdx = active;
    if (state.drawerOpen && state.drawerTab === "lyrics") {
      drawerBody.querySelectorAll(".lyric-line").forEach(el => {
        const idx = Number(el.dataset.idx);
        const isNow = idx === active;
        el.classList.toggle("active", isNow);
        el.classList.toggle("past", active >= 0 && idx < active);
        el.classList.toggle("near", !isNow && active >= 0 && Math.abs(idx - active) === 1);
        if (isNow) setLyricScrollTarget("drawer", drawerBody, el, instantScroll);
      });
    }
    const focusList = document.getElementById("focusLyricsList");
    if (focusList) {
      focusList.querySelectorAll(".focus-lyric-line").forEach(el => {
        const idx = Number(el.dataset.idx);
        const isNow = idx === active;
        const dist = active >= 0 ? Math.abs(idx - active) : 99;
        el.classList.toggle("active", isNow);
        el.classList.toggle("past", active >= 0 && idx < active);
        el.classList.toggle("near", !isNow && dist === 1);
        el.classList.toggle("near-2", !isNow && dist === 2);
        if (isNow && state.focusMode) {
          setLyricScrollTarget("focus", focusList, el, instantScroll);
        }
      });
    }
  }
}

// Navigation & UI events
document.querySelectorAll(".nav-btn").forEach(btn => {
  btn.onclick = async () => {
    state.view = btn.dataset.view;
    if (isCloudActive()) {
      window.GlassWaveCloud.unsubscribePlaylistTracks();
    }
    updateNavHighlight();
    renderPlaylistsSidebar();
    if (state.view === "local") {
      state.localTracks = await callBackend("list_local_tracks").catch(() => []);
      await refreshLocalAvailability(state.localTracks);
    } else if (state.view === "home") {
      await refreshHomeData();
    }
    renderMainView();
  };
});

let searchDebounceTimer = null;
let searchRequestId = 0;

async function runLiveSearch(rawQuery) {
  const q = rawQuery.trim();
  const myId = ++searchRequestId;

  if (!q) {
    state.isSearching = false;
    state.searchResults = [];
    if (state.view === "search") renderSearch();
    return;
  }

  state.view = "search";
  state.isSearching = true;
  updateNavHighlight();
  renderSearch();

  try {
    const results = await callBackend("search_tracks", { query: q, platform: state.platform });
    if (myId !== searchRequestId) return; // ignore stale response from earlier keystrokes
    state.isSearching = false;
    state.searchResults = results;
    if (state.view === "search") renderSearch();
    if (results.length > 0) prefetchTrackSilent(results[0]);
  } catch (err) {
    if (myId !== searchRequestId) return;
    state.isSearching = false;
    if (state.view === "search") renderSearch();
    showToast(`Search error: ${err}`, 3500);
  }
}

const searchInputEl = document.getElementById("searchInput");

searchInputEl.addEventListener("input", () => {
  clearTimeout(searchDebounceTimer);
  const q = searchInputEl.value.trim();
  if (!q) {
    runLiveSearch("");
    return;
  }
  const isUrl = q.startsWith("http://") || q.startsWith("https://");
  if (!isUrl && q.length < 2 && state.platform !== "local") return;
  const delay = state.platform === "local" ? 70 : state.platform === "soundcloud" ? 380 : isUrl ? 120 : 180;
  searchDebounceTimer = setTimeout(() => runLiveSearch(q), delay);
});

document.querySelectorAll("#platformPills .chip").forEach(chip => {
  chip.onclick = () => {
    state.platform = chip.dataset.platform;
    document.querySelectorAll("#platformPills .chip").forEach(c => c.classList.toggle("active", c === chip));
    const q = searchInputEl.value.trim();
    if (q) {
      clearTimeout(searchDebounceTimer);
      runLiveSearch(q);
    }
  };
});

document.getElementById("searchForm").onsubmit = (e) => {
  e.preventDefault();
  clearTimeout(searchDebounceTimer);
  runLiveSearch(searchInputEl.value);
};

document.getElementById("openPlaylistModalBtn").onclick = () => {
  const box = document.getElementById("newPlaylistBox");
  box.classList.toggle("hidden");
  if (!box.classList.contains("hidden")) document.getElementById("newPlaylistInput").focus();
};

document.getElementById("createPlaylistBtn").onclick = async () => {
  const input = document.getElementById("newPlaylistInput");
  const name = input.value.trim();
  if (!name) return;
  try {
    let pl;
    if (isCloudActive()) {
      pl = await window.GlassWaveCloud.createPlaylist(name);
      if (!state.playlists.some(p => String(p.id) === String(pl.id))) {
        state.playlists = [pl, ...state.playlists];
        renderPlaylistsSidebar();
      }
    } else {
      pl = await callBackend("create_playlist", { name });
      await loadPlaylists();
    }
    input.value = "";
    document.getElementById("newPlaylistBox").classList.add("hidden");
    openPlaylist(pl.id);
  } catch (err) {
    showToast(String(err?.message || err), 3500);
  }
};

document.getElementById("newPlaylistInput")?.addEventListener("keydown", (e) => {
  if (e.key === "Enter") document.getElementById("createPlaylistBtn").click();
});

document.getElementById("playPauseBtn").onclick = () => {
  if (!audio.src) return;
  if (resumeAfterSeek) {
    cancelPendingSeek();
    audio.pause();
    updatePlayButtons(false);
    return;
  }
  if (audio.paused) {
    initAudioVisualizer();
    audio.play();
    resetSmoothClock();
    updatePlayButtons(true);
    startVisualizerLoop();
    startLyricLoop();
  } else {
    audio.pause();
    updatePlayButtons(false);
  }
};

document.getElementById("nextBtn").onclick = () => {
  if (!state.queue.length) return;
  if (state.shuffle) {
    state.currentIndex = Math.floor(Math.random() * state.queue.length);
  } else if (state.currentIndex + 1 < state.queue.length) {
    state.currentIndex++;
  } else {
    return;
  }
  startCurrentTrack();
};

document.getElementById("prevBtn").onclick = () => {
  if (getDisplayTime() > 3) {
    commitSeek(0);
    return;
  }
  if (state.currentIndex > 0) {
    state.currentIndex--;
    startCurrentTrack();
  }
};

document.getElementById("shuffleBtn").onclick = (e) => {
  state.shuffle = !state.shuffle;
  e.currentTarget.classList.toggle("active", state.shuffle);
};

document.getElementById("repeatBtn").onclick = (e) => {
  state.repeat = !state.repeat;
  e.currentTarget.classList.toggle("active", state.repeat);
};

document.getElementById("lyricsToggleBtn").onclick = () => toggleDrawer("lyrics");
document.getElementById("queueToggleBtn").onclick = () => toggleDrawer("queue");
document.getElementById("closeDrawerBtn").onclick = () => toggleDrawer(state.drawerTab);
document.querySelectorAll(".drawer-tab").forEach(tab => {
  tab.onclick = () => {
    state.drawerTab = tab.dataset.drawer;
    document.querySelectorAll(".drawer-tab").forEach(t => t.classList.toggle("active", t === tab));
    renderDrawer();
  };
});

// Wave-as-Timeline scrubbing (works on both normal bar wave & Focus Mode wave)
// Previews smoothly at 60fps while dragging and commits a single crisp seek on release.
function calcWaveFrac(canvas, clientX) {
  const rect = canvas.getBoundingClientRect();
  if (rect.width <= 0) return 0;
  return Math.min(1, Math.max(0, (clientX - rect.left) / rect.width));
}

function previewScrub(canvas, clientX) {
  if (!canvas || !Number.isFinite(audio.duration) || audio.duration <= 0) return;
  const frac = calcWaveFrac(canvas, clientX);
  scrubState.frac = frac;
  const previewSec = frac * audio.duration;
  updateTimeLabels(previewSec, audio.duration);
  redrawStaticTimeline();
  syncActiveLyric(previewSec, false);
}

function finishWaveScrub() {
  if (!scrubState.canvas) return;
  const frac = scrubState.frac;
  scrubState.canvas = null;
  scrubState.frac = null;
  if (frac !== null && Number.isFinite(audio.duration) && audio.duration > 0) {
    commitSeek(frac * audio.duration);
  }
}

for (const id of ["eqCanvas", "focusWaveCanvas"]) {
  const c = document.getElementById(id);
  if (!c) continue;
  c.addEventListener("mousedown", (e) => {
    if (e.button !== 0) return;
    if (!Number.isFinite(audio.duration) || audio.duration <= 0) return;
    scrubState.canvas = c;
    previewScrub(c, e.clientX);
  });
  c.addEventListener("touchstart", (e) => {
    if (!e.touches.length) return;
    if (!Number.isFinite(audio.duration) || audio.duration <= 0) return;
    scrubState.canvas = c;
    previewScrub(c, e.touches[0].clientX);
  }, { passive: true });
  c.addEventListener("dblclick", () => {
    wavePalette = wavePalette === "prism" ? "emerald" : "prism";
    redrawStaticTimeline();
  });
}
window.addEventListener("mousemove", (e) => {
  if (scrubState.canvas) previewScrub(scrubState.canvas, e.clientX);
});
window.addEventListener("touchmove", (e) => {
  if (scrubState.canvas && e.touches.length) {
    e.preventDefault();
    previewScrub(scrubState.canvas, e.touches[0].clientX);
  }
}, { passive: false });
window.addEventListener("mouseup", finishWaveScrub);
window.addEventListener("touchend", finishWaveScrub);
window.addEventListener("touchcancel", finishWaveScrub);
window.addEventListener("blur", finishWaveScrub);

function syncVolume(val) {
  audio.volume = val;
  const v1 = document.getElementById("volumeSlider");
  const v2 = document.getElementById("focusVolumeSlider");
  if (v1) v1.value = String(val);
  if (v2) v2.value = String(val);
}

document.getElementById("volumeSlider").oninput = (e) => syncVolume(Number(e.target.value));
document.getElementById("focusVolumeSlider")?.addEventListener("input", (e) => syncVolume(Number(e.target.value)));

// Wire Focus Mode floating transport buttons to main buttons
document.getElementById("focusPlayPauseBtn")?.addEventListener("click", () => document.getElementById("playPauseBtn").click());
document.getElementById("focusNextBtn")?.addEventListener("click", () => document.getElementById("nextBtn").click());
document.getElementById("focusPrevBtn")?.addEventListener("click", () => document.getElementById("prevBtn").click());
document.getElementById("focusShuffleBtn")?.addEventListener("click", () => {
  document.getElementById("shuffleBtn").click();
  document.getElementById("focusShuffleBtn").classList.toggle("active", state.shuffle);
});
document.getElementById("focusRepeatBtn")?.addEventListener("click", () => {
  document.getElementById("repeatBtn").click();
  document.getElementById("focusRepeatBtn").classList.toggle("active", state.repeat);
});

audio.ontimeupdate = () => {
  if (!Number.isFinite(audio.duration) || audio.duration <= 0) return;
  if (scrubState.canvas || pendingSeekTime !== null) return;
  if (!audio.paused && audio.readyState >= 3) {
    isAudioBuffering = false;
  }
  updateTimeLabels(audio.currentTime, audio.duration);
  if (audio.paused) redrawStaticTimeline();
  syncActiveLyric(audio.currentTime, false);
  if (state.focusMode && focusBgVideo && loadedVideoUrl) {
    if (isAudioActivelyPlaying() && focusBgVideo.paused && focusBgVideo.readyState >= 2) {
      focusBgVideo.play().catch(() => {});
    }
    if (!focusBgVideo.paused && !focusBgVideo.seeking) {
      syncFocusVideoTime(audio.currentTime, false);
    }
  }
};

audio.addEventListener("canplay", () => {
  if (!audio.paused && !audio.ended) {
    isAudioBuffering = false;
    updateFocusVideoPlayback();
  }
});

audio.addEventListener("seeked", () => {
  if (pendingSeekTime !== null || resumeAfterSeek) {
    finishPendingSeek();
  } else {
    resetSmoothClock();
    syncActiveLyric(audio.currentTime || 0, false);
    syncFocusVideoTime(audio.currentTime || 0, true);
    startLyricLoop();
  }
});

audio.addEventListener("play", () => {
  if (audioCtx && audioCtx.state === "suspended") {
    audioCtx.resume().catch(() => {});
  }
  resetSmoothClock();
  resetAudioHealth(false);
  startAudioWatchdog();
  startLyricLoop();
  updateFocusVideoPlayback();
});

audio.addEventListener("playing", () => {
  if (audioCtx && audioCtx.state === "suspended") {
    audioCtx.resume().catch(() => {});
  }
  isAudioBuffering = false;
  document.body.classList.add("is-playing");
  lastAudioProgressTime = Number.isFinite(audio.currentTime) ? audio.currentTime : 0;
  lastAudioProgressAt = performance.now();
  resetSmoothClock();
  startVisualizerLoop();
  startLyricLoop();
  updateFocusVideoPlayback();
  syncAndroidNativeMedia(true);
});

audio.addEventListener("waiting", () => {
  isAudioBuffering = true;
  focusBgVideo?.pause();
});

// Note: HTMLMediaElement `stalled` only means network fetch paused (normal when buffer is full).
// Never pause video or mark audio buffering on `stalled` — let `waiting` & the watchdog handle real stalls.
audio.addEventListener("stalled", () => {});

audio.addEventListener("error", () => {
  focusBgVideo?.pause();
  if (!audio.src || isRecoveringAudio || pendingSeekTime !== null) return;
  if (state.queue[state.currentIndex]) {
    recoverStalledAudio("media-error");
  }
});

audio.addEventListener("pause", () => {
  isAudioBuffering = false;
  if (pendingSeekTime === null && !isRecoveringAudio && !isSwitchingTrack) {
    document.body.classList.remove("is-playing");
  }
  resetSmoothClock();
  focusBgVideo?.pause();
  if (!isSwitchingTrack && !isRecoveringAudio) {
    syncAndroidNativeMedia(false);
  }
});

audio.onended = () => {
  isAudioBuffering = false;
  focusBgVideo?.pause();
  if (state.repeat) {
    audio.currentTime = 0;
    audio.play();
    return;
  }
  if (state.currentIndex + 1 < state.queue.length) {
    state.currentIndex++;
    startCurrentTrack();
  } else {
    updatePlayButtons(false);
  }
};

let cloudBound = false;

function bindCloudSync() {
  if (cloudBound || !window.GlassWaveCloud) return;
  cloudBound = true;

  const signInBtn = document.getElementById("googleSignInBtn");
  const signInLabel = document.getElementById("googleSignInLabel");
  const signOutBtn = document.getElementById("googleSignOutBtn");
  const pendingActions = document.getElementById("authPendingActions");
  const copyAuthLinkBtn = document.getElementById("copyAuthLinkBtn");
  const cancelAuthBtn = document.getElementById("cancelAuthBtn");
  let lastAuthUrl = "";

  copyAuthLinkBtn?.addEventListener("click", async () => {
    if (!lastAuthUrl) return;
    try {
      await navigator.clipboard.writeText(lastAuthUrl);
      showToast("Sign-in link copied — paste it into Chrome or Edge!");
    } catch {
      showToast(lastAuthUrl, 6000);
    }
  });

  cancelAuthBtn?.addEventListener("click", () => {
    window.GlassWaveCloud.cancelSignIn?.();
  });

  signInBtn?.addEventListener("click", async () => {
    signInBtn.disabled = true;
    lastAuthUrl = "";
    if (signInLabel) signInLabel.textContent = "Waiting for browser...";
    pendingActions?.classList.remove("hidden");
    showToast("Opening Google Sign-In in your browser...", 4500);
    try {
      await window.GlassWaveCloud.signInWithGoogle((url) => {
        lastAuthUrl = url || "";
      });
      showToast("Signed in — Cloud Sync is live!");
    } catch (err) {
      const msg = err?.message || String(err);
      if (!msg.includes("superseded") && !msg.includes("cancelled")) {
        showToast(`Sign-in failed: ${msg}`, 4500);
      } else if (msg.includes("cancelled")) {
        showToast("Sign-in cancelled");
      }
    } finally {
      signInBtn.disabled = false;
      pendingActions?.classList.add("hidden");
      if (signInLabel) signInLabel.textContent = "Sign in with Google";
    }
  });

  signOutBtn?.addEventListener("click", async () => {
    try {
      await window.GlassWaveCloud.signOut();
      showToast("Signed out — switched to local mode");
    } catch (err) {
      showToast(`Sign-out failed: ${err?.message || err}`, 3500);
    }
  });

  window.GlassWaveCloud.init({
    onAuthChange: async (user) => {
      const wasCloud = state.cloudMode;
      state.cloudUser = user;
      state.cloudMode = Boolean(user);
      renderAccountUI();

      if (user) {
        if (!wasCloud) {
          state.activePlaylistId = null;
          state.playlistTracks = [];
          if (state.view === "playlist") {
            state.view = "home";
            updateNavHighlight();
          }
          state.playlists = [];
          state.recentTracks = [];
          renderPlaylistsSidebar();
          if (state.view === "home") renderHome();
        }
      } else {
        state.activePlaylistId = null;
        state.playlistTracks = [];
        if (state.view === "playlist") {
          state.view = "home";
          updateNavHighlight();
        }
        await loadPlaylists();
        await refreshHomeData();
        renderMainView();
      }
    },
    onPlaylists: (items) => {
      if (!state.cloudMode) return;
      state.playlists = items;
      renderPlaylistsSidebar();
      if (pickerTrack) renderPlaylistPickerList();
      if (state.view === "playlist") {
        const stillExists = items.some((p) => String(p.id) === String(state.activePlaylistId));
        if (!stillExists) {
          window.GlassWaveCloud.unsubscribePlaylistTracks();
          state.activePlaylistId = null;
          state.playlistTracks = [];
          state.view = "home";
          updateNavHighlight();
          renderHome();
        } else {
          renderPlaylistView();
        }
      }
    },
    onPlaylistTracks: async (playlistId, tracks) => {
      if (!state.cloudMode || String(state.activePlaylistId) !== String(playlistId)) return;
      await refreshLocalAvailability(tracks);
      if (String(state.activePlaylistId) !== String(playlistId)) return;
      state.playlistTracks = tracks;
      if (state.view === "playlist") renderPlaylistView();
    },
    onRecents: async (tracks) => {
      if (!state.cloudMode) return;
      await refreshLocalAvailability(tracks);
      state.recentTracks = tracks;
      if (state.view === "home") renderHome();
    },
    onError: (msg) => {
      showToast(msg, 4500);
    },
  });
}

if (window.GlassWaveCloud) {
  bindCloudSync();
} else {
  window.addEventListener("glasswave-cloud-ready", bindCloudSync, { once: true });
}

// Initial boot
(async () => {
  audio.volume = 0.85;
  renderAccountUI();
  await loadPlaylists();
  await refreshHomeData();
  renderHome();
  window.addEventListener("resize", redrawStaticTimeline);

  // Auto-download self-contained yt-dlp binary on first launch (zero PATH setup)
  if (invoke) {
    const setupTimer = setTimeout(() => {
      showToast("Setting up audio engine (first launch only)...", 0);
    }, 350);
    try {
      const freshlyDownloaded = await callBackend("ensure_audio_engine");
      clearTimeout(setupTimer);
      if (freshlyDownloaded) showToast("Audio engine ready — search any song!");
    } catch (err) {
      clearTimeout(setupTimer);
      showToast(`Audio engine setup failed: ${err}`, 5000);
    }
  }
})();


// ============================================================
// FULL-WINDOW FOCUS MODE + EDGE HOVER SLIDE CONTROLLERS
// ============================================================
function setFocusMode(enabled) {
  state.focusMode = enabled;
  document.body.classList.toggle("focus-mode", enabled);
  document.getElementById("focusStage")?.setAttribute("aria-hidden", String(!enabled));
  if (!enabled) {
    document.body.classList.remove("reveal-left", "reveal-right", "reveal-bottom", "mobile-nav-open", "mobile-drawer-open");
    if (window.innerWidth <= 820 && state.drawerOpen) {
      state.drawerOpen = false;
      sideDrawer?.classList.add("hidden");
    }
    focusBgVideo?.pause();
  } else {
    lyricScroll.focus.initialized = false;
    renderFocusLyrics();
    if (!state.drawerOpen) {
      state.drawerTab = "queue";
      renderDrawer();
    }
    syncActiveLyric(audio.currentTime || 0, true);
    startVisualizerLoop();
    startLyricLoop();
    updateFocusVideoPlayback();
  }
}

document.getElementById("nowPlayingTrigger")?.addEventListener("click", () => {
  setFocusMode(!state.focusMode);
});

document.getElementById("exitFocusBtn")?.addEventListener("click", () => {
  setFocusMode(false);
});



window.addEventListener("keydown", (e) => {
  if (e.key === "Escape" && pickerTrack) {
    closePlaylistPicker();
    return;
  }
  if (e.key === "Escape" && state.focusMode) {
    setFocusMode(false);
    return;
  }
  const tag = document.activeElement?.tagName;
  if (tag === "INPUT" || tag === "TEXTAREA") return;
  if (e.key === "ArrowRight" && Number.isFinite(audio.duration) && audio.duration > 0) {
    e.preventDefault();
    commitSeek(getDisplayTime() + 5);
  } else if (e.key === "ArrowLeft" && Number.isFinite(audio.duration) && audio.duration > 0) {
    e.preventDefault();
    commitSeek(getDisplayTime() - 5);
  }
});

function bindEdgeReveal(zoneId, panelId, bodyClass) {
  const zone = document.getElementById(zoneId);
  const panel = document.getElementById(panelId);
  if (!zone || !panel) return;

  let hideTimer = null;
  const show = () => {
    if (!state.focusMode) return;
    clearTimeout(hideTimer);
    if (bodyClass === "reveal-right") {
      renderDrawer();
    }
    document.body.classList.add(bodyClass);
  };
  const scheduleHide = () => {
    clearTimeout(hideTimer);
    hideTimer = setTimeout(() => {
      document.body.classList.remove(bodyClass);
    }, 240);
  };

  zone.addEventListener("mouseenter", show);
  zone.addEventListener("mouseleave", scheduleHide);
  panel.addEventListener("mouseenter", show);
  panel.addEventListener("mouseleave", scheduleHide);
}

bindEdgeReveal("leftEdgeZone", "leftSidebar", "reveal-left");
bindEdgeReveal("rightEdgeZone", "sideDrawer", "reveal-right");
bindEdgeReveal("bottomEdgeZone", "focusDock", "reveal-bottom");

// Also keep bottom player bar revealed when hovering the wave visualizer itself
const fWave = document.getElementById("focusWaveCanvas");
if (fWave) {
  fWave.addEventListener("mouseenter", () => {
    if (state.focusMode) document.body.classList.add("reveal-bottom");
  });
}

// Selecting any nav item or playlist while in Focus Mode exits back to Library cleanly
document.querySelectorAll(".nav-btn").forEach(btn => {
  btn.addEventListener("click", () => {
    if (state.focusMode) setFocusMode(false);
  });
});


// ============================================================
// MOBILE NAVIGATION DRAWER & ANDROID MEDIA SESSION CONTROLS
// ============================================================
function closeMobileOverlays() {
  document.body.classList.remove("mobile-nav-open", "mobile-drawer-open");
  if (window.innerWidth <= 820 && state.drawerOpen) {
    state.drawerOpen = false;
    sideDrawer?.classList.add("hidden");
  }
}

document.getElementById("mobileMenuBtn")?.addEventListener("click", () => {
  const next = !document.body.classList.contains("mobile-nav-open");
  document.body.classList.toggle("mobile-nav-open", next);
  if (next) document.body.classList.remove("mobile-drawer-open");
});

document.getElementById("mobileDrawerBackdrop")?.addEventListener("click", closeMobileOverlays);

document.getElementById("focusQueueBtn")?.addEventListener("click", () => {
  const isOpen = document.body.classList.contains("mobile-drawer-open");
  if (isOpen) {
    closeMobileOverlays();
    return;
  }
  state.drawerTab = "queue";
  state.drawerOpen = true;
  sideDrawer?.classList.remove("hidden");
  document.querySelectorAll(".drawer-tab").forEach(t => t.classList.toggle("active", t.dataset.drawer === "queue"));
  renderDrawer();
  document.body.classList.remove("mobile-nav-open");
  document.body.classList.add("mobile-drawer-open");
});

document.querySelectorAll(".nav-btn").forEach((btn) => {
  btn.addEventListener("click", () => {
    document.body.classList.remove("mobile-nav-open");
  });
});

document.getElementById("playlistList")?.addEventListener("click", (e) => {
  if (e.target.closest(".playlist-row")) {
    document.body.classList.remove("mobile-nav-open");
  }
});

document.getElementById("closeDrawerBtn")?.addEventListener("click", () => {
  document.body.classList.remove("mobile-drawer-open");
});

if ("mediaSession" in navigator) {
  const safeHandler = (action, fn) => {
    try {
      navigator.mediaSession.setActionHandler(action, fn);
    } catch {}
  };
  safeHandler("play", () => {
    if (audio.paused) document.getElementById("playPauseBtn")?.click();
  });
  safeHandler("pause", () => {
    if (!audio.paused) document.getElementById("playPauseBtn")?.click();
  });
  safeHandler("previoustrack", () => document.getElementById("prevBtn")?.click());
  safeHandler("nexttrack", () => document.getElementById("nextBtn")?.click());
  safeHandler("seekto", (details) => {
    if (details && Number.isFinite(details.seekTime)) {
      commitSeek(details.seekTime);
    }
  });
}
