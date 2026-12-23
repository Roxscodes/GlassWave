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
};

const audio = document.getElementById("audio");
const contentArea = document.getElementById("contentArea");
const playlistList = document.getElementById("playlistList");
const sideDrawer = document.getElementById("sideDrawer");
const drawerBody = document.getElementById("drawerBody");
const toastEl = document.getElementById("toast");
const ambientBg = document.getElementById("ambientBg");

// Web Audio API real-time FFT analyzer for smooth glowing multi-layer wave on top of the timeline
let audioCtx = null;
let analyser = null;
let freqData = null;
const WAVE_POINTS = 28;
let smoothedWave = new Float32Array(WAVE_POINTS);
let rafId = null;
let wavePalette = "violet"; // click wave to toggle between "violet" (neon purple/pink) and "mint" (cyan/emerald)
let playRequestId = 0;

const WAVE_THEMES = {
  violet: {
    mainStroke: "#e9d5ff",
    mainGlow: "#a855f7",
    fillTop: "rgba(168, 85, 247, 0.42)",
    fillMid: "rgba(236, 72, 153, 0.22)",
    sub1: "rgba(99, 102, 241, 0.72)",
    sub2: "rgba(236, 72, 153, 0.65)",
  },
  mint: {
    mainStroke: "#d1fae5",
    mainGlow: "#34d399",
    fillTop: "rgba(52, 211, 153, 0.42)",
    fillMid: "rgba(34, 211, 238, 0.20)",
    sub1: "rgba(34, 211, 238, 0.72)",
    sub2: "rgba(16, 185, 129, 0.68)",
  },
};

document.getElementById("eqCanvas")?.addEventListener("click", () => {
  wavePalette = wavePalette === "violet" ? "mint" : "violet";
});

function initAudioVisualizer() {
  if (audioCtx) {
    if (audioCtx.state === "suspended") audioCtx.resume();
    return;
  }
  const Ctx = window.AudioContext || window.webkitAudioContext;
  audioCtx = new Ctx();
  const src = audioCtx.createMediaElementSource(audio);
  analyser = audioCtx.createAnalyser();
  analyser.fftSize = 256;
  analyser.smoothingTimeConstant = 0.82;
  src.connect(analyser);
  analyser.connect(audioCtx.destination);
  freqData = new Uint8Array(analyser.frequencyBinCount);
}

function drawSmoothCurve(ctx, pts, baseY, strokeColor, glowColor, lineWidth, fillGrad) {
  if (pts.length < 2) return;
  ctx.save();
  ctx.beginPath();
  ctx.moveTo(pts[0].x, pts[0].y);
  for (let i = 0; i < pts.length - 1; i++) {
    const midX = (pts[i].x + pts[i + 1].x) * 0.5;
    const midY = (pts[i].y + pts[i + 1].y) * 0.5;
    ctx.quadraticCurveTo(pts[i].x, pts[i].y, midX, midY);
  }
  const last = pts[pts.length - 1];
  ctx.lineTo(last.x, last.y);

  if (fillGrad) {
    ctx.save();
    ctx.lineTo(last.x, baseY);
    ctx.lineTo(pts[0].x, baseY);
    ctx.closePath();
    ctx.fillStyle = fillGrad;
    ctx.fill();
    ctx.restore();
  }

  ctx.strokeStyle = strokeColor;
  ctx.lineWidth = lineWidth;
  ctx.shadowColor = glowColor;
  ctx.shadowBlur = lineWidth * 4.5;
  ctx.lineCap = "round";
  ctx.lineJoin = "round";
  ctx.stroke();
  ctx.restore();
}

function startVisualizerLoop() {
  if (rafId) return;
  const canvas = document.getElementById("eqCanvas");
  const ctx = canvas.getContext("2d");

  function frame(now) {
    const dpr = window.devicePixelRatio || 1;
    const cssW = Math.max(180, canvas.clientWidth || 480);
    const cssH = Math.max(36, canvas.clientHeight || 44);
    const targetW = Math.round(cssW * dpr);
    const targetH = Math.round(cssH * dpr);
    if (canvas.width !== targetW || canvas.height !== targetH) {
      canvas.width = targetW;
      canvas.height = targetH;
    }

    ctx.clearRect(0, 0, canvas.width, canvas.height);
    const w = canvas.width;
    const h = canvas.height;
    const baseY = h - 2 * dpr;
    const maxAmp = h - 7 * dpr;

    if (analyser && !audio.paused) {
      analyser.getByteFrequencyData(freqData);
    }

    let anyActive = false;
    for (let i = 0; i < WAVE_POINTS; i++) {
      // Taper edges smoothly to zero like a mountain envelope (matching reference wave look)
      const norm = i / (WAVE_POINTS - 1);
      const envelope = Math.pow(Math.sin(norm * Math.PI), 1.35);
      // Mirror frequency energy slightly around center for balanced twin-peak silhouette
      const distCenter = Math.abs(norm - 0.5) * 2;
      const binIdx = Math.min(freqData ? freqData.length - 1 : 0, Math.floor(2 + distCenter * 34));
      const raw = analyser && !audio.paused ? (freqData[binIdx] / 255) : 0;
      const target = raw * envelope;
      smoothedWave[i] = target > smoothedWave[i]
        ? smoothedWave[i] * 0.45 + target * 0.55
        : smoothedWave[i] * 0.84 + target * 0.16;
      if (smoothedWave[i] > 0.008) anyActive = true;
    }

    const theme = WAVE_THEMES[wavePalette] || WAVE_THEMES.violet;
    const t = now * 0.003;

    // Build main wave + 2 softer harmonic background waves
    const mainPts = [];
    const subPts1 = [];
    const subPts2 = [];
    for (let i = 0; i < WAVE_POINTS; i++) {
      const norm = i / (WAVE_POINTS - 1);
      const x = norm * w;
      const env = Math.pow(Math.sin(norm * Math.PI), 1.35);
      const amp = smoothedWave[i];
      mainPts.push({ x, y: baseY - amp * maxAmp });

      const ripple1 = 0.62 + 0.38 * Math.sin(norm * 14 + t);
      const ripple2 = 0.58 + 0.42 * Math.cos(norm * 18 - t * 1.25);
      subPts1.push({ x, y: baseY - amp * maxAmp * 0.62 * ripple1 * env });
      subPts2.push({ x, y: baseY - amp * maxAmp * 0.50 * ripple2 * env });
    }

    const fillGrad = ctx.createLinearGradient(0, 0, 0, baseY);
    fillGrad.addColorStop(0, theme.fillTop);
    fillGrad.addColorStop(0.55, theme.fillMid);
    fillGrad.addColorStop(1, "rgba(0, 0, 0, 0)");

    drawSmoothCurve(ctx, subPts2, baseY, theme.sub2, theme.sub2, 1.2 * dpr, null);
    drawSmoothCurve(ctx, subPts1, baseY, theme.sub1, theme.sub1, 1.4 * dpr, null);
    drawSmoothCurve(ctx, mainPts, baseY, theme.mainStroke, theme.mainGlow, 2.2 * dpr, fillGrad);

    if (!audio.paused || anyActive) {
      rafId = requestAnimationFrame(frame);
    } else {
      rafId = null;
    }
  }

  rafId = requestAnimationFrame(frame);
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

async function playTrack(track, listContext = null) {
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

async function startCurrentTrack() {
  const track = state.queue[state.currentIndex];
  if (!track) return;

  const myReq = ++playRequestId;
  audio.pause();
  updateNowPlayingUI(track);
  showToast(`Streaming "${track.title}"...`, 0);
  loadLyrics(track);

  try {
    const ready = await callBackend("prepare_track", { track });
    if (myReq !== playRequestId) return; // user switched to another track already
    initAudioVisualizer();
    audio.src = ready.stream_url;
    await audio.play();
    if (myReq !== playRequestId) return;
    toastEl.classList.add("hidden");
    updatePlayButtons(true);
    startVisualizerLoop();
    refreshHomeData();
    if (state.drawerOpen && state.drawerTab === "queue") renderDrawer();
    renderMainView();
  } catch (err) {
    if (myReq !== playRequestId) return;
    showToast(`Playback failed: ${err}`, 4500);
    updatePlayButtons(false);
  }
}

function updateNowPlayingUI(track) {
  document.getElementById("npTitle").textContent = track.title;
  document.getElementById("npArtist").textContent = track.artist;

  const badge = document.getElementById("npBadge");
  badge.textContent = track.platform;
  badge.className = `badge ${track.platform}`;

  const cover = document.getElementById("npCover");
  const fallback = document.getElementById("npCoverFallback");
  if (track.thumbnail_url) {
    cover.src = track.thumbnail_url;
    cover.classList.remove("hidden");
    fallback.classList.add("hidden");
    ambientBg.style.backgroundImage = `url("${track.thumbnail_url}")`;
  } else {
    cover.classList.add("hidden");
    fallback.classList.remove("hidden");
    ambientBg.style.backgroundImage = "";
  }
}

function updatePlayButtons(isPlaying) {
  document.getElementById("playIcon").classList.toggle("hidden", isPlaying);
  document.getElementById("pauseIcon").classList.toggle("hidden", !isPlaying);
}

async function loadLyrics(track) {
  state.lyrics = [];
  state.activeLyricIdx = -1;
  if (state.drawerOpen && state.drawerTab === "lyrics") renderDrawer();
  try {
    state.lyrics = await callBackend("get_lyrics", {
      sourceId: track.source_id,
      artist: track.artist,
      title: track.title,
    });
    if (state.drawerOpen && state.drawerTab === "lyrics") renderDrawer();
  } catch {
    state.lyrics = [];
  }
}

async function loadPlaylists() {
  try {
    state.playlists = await callBackend("list_playlists");
  } catch {
    state.playlists = [];
  }
  renderPlaylistsSidebar();
}

async function refreshHomeData() {
  try {
    state.recentTracks = await callBackend("list_recent_tracks");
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
    row.className = "playlist-row" + (state.view === "playlist" && state.activePlaylistId === pl.id ? " active" : "");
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
  const tracks = await callBackend("get_playlist_tracks", { playlistId: id });
  state.playlistTracks = tracks;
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
    const card = document.createElement("div");
    card.className = "music-card";
    card.innerHTML = `
      <div class="card-art-wrap">
        ${track.thumbnail_url ? `<img src="${esc(track.thumbnail_url)}" alt="" />` : "♫"}
        <button class="card-play-fab" title="Play">
          <svg viewBox="0 0 24 24" width="20" height="20" fill="currentColor"><path d="M8 5v14l11-7z"/></svg>
        </button>
      </div>
      <div class="card-title">${esc(track.title)}</div>
      <div class="card-sub">${esc(track.artist)}</div>`;
    card.onclick = () => playTrack(track, state.recentTracks);
    grid.append(card);
  }
  contentArea.append(grid);
}

function renderSearch() {
  contentArea.innerHTML = `<h1 class="section-heading">Search Results</h1>`;
  if (!state.searchResults.length) {
    contentArea.innerHTML += `<p style="color:var(--muted);">Type a song, artist, or paste any YouTube / SoundCloud / Bandcamp link above and hit Enter.</p>`;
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
  const pl = state.playlists.find(p => p.id === state.activePlaylistId);
  if (!pl) {
    state.view = "home";
    renderHome();
    return;
  }
  const tracks = state.playlistTracks || [];
  contentArea.innerHTML = `
    <div class="playlist-hero">
      <div class="hero-art">${pl.cover_url ? `<img src="${esc(pl.cover_url)}" alt="" />` : "♫"}</div>
      <div>
        <div class="hero-kicker">Playlist</div>
        <h1 class="hero-title">${esc(pl.name)}</h1>
        <div style="color:var(--muted); font-size:0.86rem;">${tracks.length} songs</div>
      </div>
    </div>
    <div class="hero-actions">
      <button id="playAllBtn" class="pill-btn accent">Play All</button>
      <button id="deletePlBtn" class="pill-btn">Delete Playlist</button>
    </div>`;

  document.getElementById("playAllBtn").onclick = () => {
    if (tracks.length) playTrack(tracks[0], tracks);
  };
  document.getElementById("deletePlBtn").onclick = async () => {
    await callBackend("delete_playlist", { playlistId: pl.id });
    state.activePlaylistId = null;
    state.view = "home";
    await loadPlaylists();
    renderHome();
  };

  if (tracks.length) {
    contentArea.append(buildTrackTable(tracks, pl.id));
  } else {
    contentArea.innerHTML += `<p style="color:var(--muted);">This playlist is empty. Search for tracks and click <strong>+ Playlist</strong> to add them.</p>`;
  }
}

function buildTrackTable(tracks, playlistId) {
  const table = document.createElement("div");
  table.className = "track-table";
  const playingId = state.queue[state.currentIndex]?.source_id;

  tracks.forEach((track, i) => {
    const row = document.createElement("div");
    row.className = "track-row" + (track.source_id === playingId ? " playing" : "");
    row.innerHTML = `
      <div class="track-num">${i + 1}</div>
      <div class="track-thumb">${track.thumbnail_url ? `<img src="${esc(track.thumbnail_url)}" alt="" />` : "♫"}</div>
      <div class="track-meta">
        <div class="track-title">${esc(track.title)}</div>
        <div class="track-artist">${esc(track.artist)}</div>
      </div>
      <div><span class="badge ${esc(track.platform)}">${esc(track.platform)}</span></div>
      <div class="track-dur">${track.duration_secs ? fmtTime(track.duration_secs) : "—"}</div>
      <div class="row-actions"></div>`;

    row.querySelector(".track-thumb").onclick = () => playTrack(track, tracks);
    row.querySelector(".track-meta").onclick = () => playTrack(track, tracks);

    const actions = row.querySelector(".row-actions");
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

    if (playlistId !== null) {
      const rmBtn = document.createElement("button");
      rmBtn.className = "pill-btn";
      rmBtn.textContent = "Remove";
      rmBtn.onclick = async (e) => {
        e.stopPropagation();
        await callBackend("remove_track_from_playlist", { playlistId, sourceId: track.source_id });
        await loadPlaylists();
        await openPlaylist(playlistId);
      };
      actions.append(rmBtn);
    } else if (state.playlists.length) {
      const addBtn = document.createElement("button");
      addBtn.className = "pill-btn";
      addBtn.textContent = "+ Playlist";
      addBtn.onclick = async (e) => {
        e.stopPropagation();
        const target = state.playlists.find(p => p.id === state.activePlaylistId) || state.playlists[0];
        await callBackend("add_track_to_playlist", { playlistId: target.id, track });
        await loadPlaylists();
        showToast(`Saved to "${target.name}"`);
      };
      actions.append(addBtn);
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
  document.getElementById("lyricsToggleBtn").classList.toggle("active", state.drawerOpen && state.drawerTab === "lyrics");
  document.getElementById("queueToggleBtn").classList.toggle("active", state.drawerOpen && state.drawerTab === "queue");
  document.querySelectorAll(".drawer-tab").forEach(t => t.classList.toggle("active", t.dataset.drawer === state.drawerTab));
  if (state.drawerOpen) renderDrawer();
}

function renderDrawer() {
  drawerBody.innerHTML = "";
  if (state.drawerTab === "lyrics") {
    if (!state.lyrics.length) {
      drawerBody.innerHTML = `<p style="color:var(--muted);">No synced lyrics found for this track yet.</p>`;
      return;
    }
    state.lyrics.forEach((line, idx) => {
      const p = document.createElement("p");
      p.className = "lyric-line" + (idx === state.activeLyricIdx ? " active" : "");
      p.dataset.idx = idx;
      p.textContent = line.text;
      if (line.time_secs !== null) {
        p.onclick = () => {
          if (Number.isFinite(audio.duration)) audio.currentTime = line.time_secs;
        };
      }
      drawerBody.append(p);
    });
  } else {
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
        </div>`;
      item.onclick = () => {
        state.currentIndex = idx;
        startCurrentTrack();
      };
      drawerBody.append(item);
    });
  }
}

function syncActiveLyric(posSecs) {
  if (!state.lyrics.length) return;
  let active = -1;
  for (let i = 0; i < state.lyrics.length; i++) {
    const t = state.lyrics[i].time_secs;
    if (t !== null && t <= posSecs + 0.15) active = i;
    else if (t !== null) break;
  }
  if (active !== state.activeLyricIdx) {
    state.activeLyricIdx = active;
    if (state.drawerOpen && state.drawerTab === "lyrics") {
      drawerBody.querySelectorAll(".lyric-line").forEach(el => {
        const isNow = Number(el.dataset.idx) === active;
        el.classList.toggle("active", isNow);
        if (isNow) el.scrollIntoView({ behavior: "smooth", block: "center" });
      });
    }
  }
}

// Navigation & UI events
document.querySelectorAll(".nav-btn").forEach(btn => {
  btn.onclick = async () => {
    state.view = btn.dataset.view;
    updateNavHighlight();
    if (state.view === "local") {
      state.localTracks = await callBackend("list_local_tracks").catch(() => []);
    } else if (state.view === "home") {
      await refreshHomeData();
    }
    renderMainView();
  };
});

document.querySelectorAll("#platformPills .chip").forEach(chip => {
  chip.onclick = () => {
    state.platform = chip.dataset.platform;
    document.querySelectorAll("#platformPills .chip").forEach(c => c.classList.toggle("active", c === chip));
  };
});

document.getElementById("searchForm").onsubmit = async (e) => {
  e.preventDefault();
  const q = document.getElementById("searchInput").value.trim();
  if (!q) return;
  state.view = "search";
  updateNavHighlight();
  showToast(`Searching "${q}"...`, 0);
  try {
    state.searchResults = await callBackend("search_tracks", { query: q, platform: state.platform });
    toastEl.classList.add("hidden");
    renderSearch();
  } catch (err) {
    showToast(`Search error: ${err}`, 4000);
  }
};

document.getElementById("openPlaylistModalBtn").onclick = () => {
  const box = document.getElementById("newPlaylistBox");
  box.classList.toggle("hidden");
  if (!box.classList.contains("hidden")) document.getElementById("newPlaylistInput").focus();
};

document.getElementById("createPlaylistBtn").onclick = async () => {
  const input = document.getElementById("newPlaylistInput");
  if (!input.value.trim()) return;
  try {
    const pl = await callBackend("create_playlist", { name: input.value.trim() });
    input.value = "";
    document.getElementById("newPlaylistBox").classList.add("hidden");
    await loadPlaylists();
    openPlaylist(pl.id);
  } catch (err) {
    showToast(String(err), 3000);
  }
};

document.getElementById("playPauseBtn").onclick = () => {
  if (!audio.src) return;
  if (audio.paused) {
    initAudioVisualizer();
    audio.play();
    updatePlayButtons(true);
    startVisualizerLoop();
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
  if (audio.currentTime > 3) {
    audio.currentTime = 0;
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

// Scrubbable timeline
const timelineTrack = document.getElementById("timelineTrack");
let isScrubbing = false;

function seekFromEvent(e) {
  if (!Number.isFinite(audio.duration) || audio.duration <= 0) return;
  const rect = timelineTrack.getBoundingClientRect();
  const frac = Math.min(1, Math.max(0, (e.clientX - rect.left) / rect.width));
  audio.currentTime = frac * audio.duration;
}

timelineTrack.addEventListener("mousedown", (e) => {
  isScrubbing = true;
  seekFromEvent(e);
});
window.addEventListener("mousemove", (e) => { if (isScrubbing) seekFromEvent(e); });
window.addEventListener("mouseup", () => { isScrubbing = false; });

document.getElementById("volumeSlider").oninput = (e) => {
  audio.volume = Number(e.target.value);
};

audio.ontimeupdate = () => {
  if (!Number.isFinite(audio.duration) || audio.duration <= 0) return;
  const pct = (audio.currentTime / audio.duration) * 100;
  document.getElementById("timelineFill").style.width = `${pct}%`;
  document.getElementById("timelineThumb").style.left = `${pct}%`;
  document.getElementById("curTime").textContent = fmtTime(audio.currentTime);
  document.getElementById("durTime").textContent = fmtTime(audio.duration);
  syncActiveLyric(audio.currentTime);
};

audio.onended = () => {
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

// Initial boot
(async () => {
  audio.volume = 0.85;
  await loadPlaylists();
  await refreshHomeData();
  renderHome();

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
