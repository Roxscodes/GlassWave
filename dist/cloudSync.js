import { initializeApp } from "https://www.gstatic.com/firebasejs/11.0.1/firebase-app.js";
import {
  getAuth,
  GoogleAuthProvider,
  onAuthStateChanged,
  signInWithCredential,
  signInWithPopup,
  signOut as firebaseSignOut,
} from "https://www.gstatic.com/firebasejs/11.0.1/firebase-auth.js";
import {
  collection,
  doc,
  getDoc,
  getDocs,
  getFirestore,
  limit,
  onSnapshot,
  query,
  serverTimestamp,
  setDoc,
  updateDoc,
  where,
  writeBatch,
} from "https://www.gstatic.com/firebasejs/11.0.1/firebase-firestore.js";

const FIREBASE_CONFIG = {
  projectId: "gen-lang-client-0791920996",
  appId: "1:744714275796:web:b90394458209327e25e441",
  apiKey: "AIzaSyB5Uoi7yuGytU9plkrijRVLXrEIDawmkB4",
  authDomain: "gen-lang-client-0791920996.firebaseapp.com",
  firestoreDatabaseId: "ai-studio-glasswave-aeccf6bc-e8d1-48f8-929d-1987c093ee02",
  storageBucket: "gen-lang-client-0791920996.firebasestorage.app",
  messagingSenderId: "744714275796",
};

const app = initializeApp(FIREBASE_CONFIG);
const db = getFirestore(app, FIREBASE_CONFIG.firestoreDatabaseId);
const auth = getAuth(app);

const CLOUD_PLATFORMS = new Set(["youtube", "audius", "local"]);

export function makeTrackDocId(sourceId) {
  let h1 = 0x811c9dc5;
  let h2 = 0x9e3779b9;
  const s = String(sourceId || "").trim();
  for (let i = 0; i < s.length; i++) {
    const code = s.charCodeAt(i);
    h1 ^= code;
    h1 = Math.imul(h1, 0x01000193);
    h2 ^= code + i;
    h2 = Math.imul(h2, 0x85ebca6b);
  }
  return `trk_${(h1 >>> 0).toString(16).padStart(8, "0")}${(h2 >>> 0).toString(16).padStart(8, "0")}`;
}

function clampStr(val, maxLen, fallback = "") {
  const s = String(val ?? "").trim();
  if (!s) return fallback.slice(0, maxLen);
  return s.length > maxLen ? s.slice(0, maxLen) : s;
}

function toMillis(ts) {
  if (!ts) return Date.now();
  if (typeof ts.toMillis === "function") return ts.toMillis();
  if (typeof ts.seconds === "number") return ts.seconds * 1000 + Math.floor((ts.nanoseconds || 0) / 1e6);
  return 0;
}

function extractYouTubeVideoId(sourceId, explicitId) {
  const exp = clampStr(explicitId, 32, "");
  if (exp) return exp;
  const s = String(sourceId || "").trim();
  const m =
    s.match(/[?&]v=([a-zA-Z0-9_-]{6,20})/) ||
    s.match(/youtu\.be\/([a-zA-Z0-9_-]{6,20})/) ||
    s.match(/youtube\.com\/shorts\/([a-zA-Z0-9_-]{6,20})/) ||
    s.match(/^(?:youtube|yt):(?:\/\/)?([a-zA-Z0-9_-]{6,20})$/i);
  return m ? m[1].slice(0, 32) : "";
}

function extractAudiusId(sourceId, explicitId) {
  const exp = clampStr(explicitId, 64, "");
  if (exp) return exp;
  const s = String(sourceId || "").trim();
  const m =
    s.match(/^audius:(?:\/\/)?([a-zA-Z0-9_-]{1,64})$/i) ||
    s.match(/audius\.co\/v1\/tracks\/([a-zA-Z0-9_-]{1,64})/i);
  return m ? m[1].slice(0, 64) : "";
}

function normalizePlatform(track) {
  const p = String(track?.platform || "").trim().toLowerCase();
  if (CLOUD_PLATFORMS.has(p)) return p;
  const sid = String(track?.source_id || "").toLowerCase();
  if (sid.includes("youtube.com") || sid.includes("youtu.be") || sid.startsWith("youtube:") || sid.startsWith("yt:")) {
    return "youtube";
  }
  if (sid.startsWith("audius:") || sid.includes("audius.co")) {
    return "audius";
  }
  if (sid.startsWith("local://")) {
    return "local";
  }
  return null;
}

function buildCloudTrackFields(track) {
  const platform = normalizePlatform(track);
  if (!platform) return null;

  const sourceId = clampStr(track.source_id, 300, "");
  if (!sourceId) return null;

  const title = clampStr(track.title, 200, "Untitled");
  const artist = clampStr(track.artist, 150, "Unknown Artist");
  const rawDur = Number(track.duration_secs);
  const durationSecs = Number.isFinite(rawDur) && rawDur > 0 ? Math.min(86400, Math.round(rawDur)) : 0;
  const thumbnailUrl = clampStr(track.thumbnail_url, 500, "");
  const videoId = platform === "youtube" ? extractYouTubeVideoId(sourceId, track.video_id) : "";
  const audiusId = platform === "audius" ? extractAudiusId(sourceId, track.audius_id) : "";

  return {
    sourceId,
    platform,
    title,
    artist,
    durationSecs,
    thumbnailUrl,
    videoId,
    audiusId,
  };
}

function cloudTrackDocToAppTrack(docSnap) {
  const d = docSnap.data() || {};
  const sourceId = String(d.sourceId || "");
  const platform = String(d.platform || "youtube");
  const localPath = platform === "local" && sourceId.startsWith("local://")
    ? sourceId.slice("local://".length)
    : null;
  const dur = Number(d.durationSecs);
  return {
    source_id: sourceId,
    platform,
    title: String(d.title || "Untitled"),
    artist: String(d.artist || "Unknown Artist"),
    duration_secs: Number.isFinite(dur) && dur > 0 ? Math.round(dur) : null,
    thumbnail_url: d.thumbnailUrl ? String(d.thumbnailUrl) : null,
    local_path: localPath,
    video_id: d.videoId ? String(d.videoId) : null,
    audius_id: d.audiusId ? String(d.audiusId) : null,
    _position: typeof d.position === "number" ? d.position : 0,
    _addedAtMs: toMillis(d.addedAt),
    _playedAtMs: toMillis(d.playedAt),
  };
}

function makePlaylistId() {
  const ts = Date.now().toString(36);
  const rand = Math.random().toString(36).slice(2, 10);
  return `pl_${ts}_${rand}`.replace(/[^a-zA-Z0-9_-]/g, "").slice(0, 128);
}

let currentUser = null;
let profileReadyPromise = null;
let unsubPlaylists = null;
let unsubRecents = null;
let unsubActiveTracks = null;
let subscribedPlaylistId = null;

const callbacks = {
  onAuthChange: null,
  onPlaylists: null,
  onRecents: null,
  onPlaylistTracks: null,
  onError: null,
};

function stopAllListeners() {
  if (unsubPlaylists) {
    unsubPlaylists();
    unsubPlaylists = null;
  }
  if (unsubRecents) {
    unsubRecents();
    unsubRecents = null;
  }
  if (unsubActiveTracks) {
    unsubActiveTracks();
    unsubActiveTracks = null;
  }
  subscribedPlaylistId = null;
}

async function ensureUserProfile(user) {
  if (!user) return;
  const uid = user.uid;
  const ref = doc(db, "users", uid);
  const displayName = clampStr(user.displayName || user.email?.split("@")[0], 80, "GlassWave User");
  const email = clampStr(user.email, 200, "");
  const photoUrl = clampStr(user.photoURL, 500, "");

  let exists = false;
  try {
    const snap = await getDoc(ref);
    exists = snap.exists();
  } catch {
    exists = false;
  }

  if (!exists) {
    try {
      await setDoc(ref, {
        ownerId: uid,
        displayName,
        email,
        photoUrl,
        createdAt: serverTimestamp(),
        updatedAt: serverTimestamp(),
      });
    } catch {
      await updateDoc(ref, {
        displayName,
        email,
        photoUrl,
        updatedAt: serverTimestamp(),
      });
    }
  } else {
    await updateDoc(ref, {
      displayName,
      email,
      photoUrl,
      updatedAt: serverTimestamp(),
    });
  }
}

async function ensureReadyUid() {
  if (!currentUser) throw new Error("Not signed in");
  if (profileReadyPromise) await profileReadyPromise;
  return currentUser.uid;
}

function startCoreListeners(uid) {
  stopAllListeners();

  const playlistsQuery = query(
    collection(db, "users", uid, "playlists"),
    where("ownerId", "==", uid),
    limit(50)
  );
  unsubPlaylists = onSnapshot(
    playlistsQuery,
    (snap) => {
      const items = snap.docs
        .map((docSnap) => {
          const d = docSnap.data() || {};
          return {
            id: docSnap.id,
            name: String(d.name || "Untitled Playlist"),
            track_count: typeof d.trackCount === "number" ? d.trackCount : 0,
            cover_url: d.coverUrl ? String(d.coverUrl) : null,
            _updatedAtMs: toMillis(d.updatedAt),
          };
        })
        .sort((a, b) => b._updatedAtMs - a._updatedAtMs);
      callbacks.onPlaylists?.(items);
    },
    (err) => {
      console.error("Firestore playlists listener error:", err);
      callbacks.onError?.(`Playlist sync error: ${err.message || err}`);
    }
  );

  const recentsQuery = query(
    collection(db, "users", uid, "recentTracks"),
    where("ownerId", "==", uid),
    limit(50)
  );
  unsubRecents = onSnapshot(
    recentsQuery,
    (snap) => {
      const tracks = snap.docs
        .map(cloudTrackDocToAppTrack)
        .sort((a, b) => b._playedAtMs - a._playedAtMs)
        .slice(0, 12);
      callbacks.onRecents?.(tracks);
    },
    (err) => {
      console.error("Firestore recents listener error:", err);
      callbacks.onError?.(`Recents sync error: ${err.message || err}`);
    }
  );
}

function subscribePlaylistTracks(playlistId) {
  if (unsubActiveTracks) {
    unsubActiveTracks();
    unsubActiveTracks = null;
  }
  subscribedPlaylistId = playlistId || null;
  if (!currentUser || !playlistId) return;

  const uid = currentUser.uid;
  const tracksQuery = query(
    collection(db, "users", uid, "playlists", String(playlistId), "tracks"),
    where("ownerId", "==", uid),
    limit(200)
  );
  unsubActiveTracks = onSnapshot(
    tracksQuery,
    (snap) => {
      const tracks = snap.docs
        .map(cloudTrackDocToAppTrack)
        .sort((a, b) => {
          if (a._position !== b._position) return a._position - b._position;
          return a._addedAtMs - b._addedAtMs;
        });
      callbacks.onPlaylistTracks?.(String(playlistId), tracks);
    },
    (err) => {
      console.error("Firestore tracks listener error:", err);
      callbacks.onError?.(`Playlist tracks sync error: ${err.message || err}`);
    }
  );
}

async function createPlaylist(name) {
  const uid = await ensureReadyUid();
  const cleanName = clampStr(name, 80, "");
  if (!cleanName) throw new Error("Playlist name cannot be empty");

  const playlistId = makePlaylistId();
  const plRef = doc(db, "users", uid, "playlists", playlistId);
  await setDoc(plRef, {
    ownerId: uid,
    name: cleanName,
    coverUrl: "",
    trackCount: 0,
    createdAt: serverTimestamp(),
    updatedAt: serverTimestamp(),
  });

  return {
    id: playlistId,
    name: cleanName,
    track_count: 0,
    cover_url: null,
  };
}

async function renamePlaylist(playlistId, name) {
  const uid = await ensureReadyUid();
  const cleanName = clampStr(name, 80, "");
  if (!cleanName) throw new Error("Playlist name cannot be empty");

  const plRef = doc(db, "users", uid, "playlists", String(playlistId));
  await updateDoc(plRef, {
    name: cleanName,
    updatedAt: serverTimestamp(),
  });
}

async function addTrackToPlaylist(playlistId, track) {
  const uid = await ensureReadyUid();
  const fields = buildCloudTrackFields(track);
  if (!fields) {
    throw new Error("Cloud playlists support YouTube, Audius, and Local tracks.");
  }

  const pid = String(playlistId);
  const trackDocId = makeTrackDocId(fields.sourceId);
  const plRef = doc(db, "users", uid, "playlists", pid);
  const trackRef = doc(db, "users", uid, "playlists", pid, "tracks", trackDocId);

  const tracksSnap = await getDocs(
    query(
      collection(db, "users", uid, "playlists", pid, "tracks"),
      where("ownerId", "==", uid),
      limit(200)
    )
  );
  if (tracksSnap.docs.some((d) => d.id === trackDocId)) {
    return { duplicate: true };
  }

  const existingTracks = tracksSnap.docs
    .map(cloudTrackDocToAppTrack)
    .sort((a, b) => (a._position !== b._position ? a._position - b._position : a._addedAtMs - b._addedAtMs));

  const maxPos = existingTracks.reduce((m, t) => Math.max(m, t._position), -1);
  const nextPos = Math.min(100000, maxPos + 1);
  const nextCount = Math.min(10000, existingTracks.length + 1);
  const firstCover = existingTracks.find((t) => t.thumbnail_url)?.thumbnail_url || fields.thumbnailUrl || "";
  const coverUrl = clampStr(firstCover, 500, "");

  const batch = writeBatch(db);
  batch.set(trackRef, {
    ownerId: uid,
    playlistId: pid,
    sourceId: fields.sourceId,
    platform: fields.platform,
    title: fields.title,
    artist: fields.artist,
    durationSecs: fields.durationSecs,
    thumbnailUrl: fields.thumbnailUrl,
    videoId: fields.videoId,
    audiusId: fields.audiusId,
    position: nextPos,
    addedAt: serverTimestamp(),
    updatedAt: serverTimestamp(),
  });
  batch.update(plRef, {
    coverUrl,
    trackCount: nextCount,
    updatedAt: serverTimestamp(),
  });
  await batch.commit();
  return { duplicate: false };
}

async function removeTrackFromPlaylist(playlistId, sourceId) {
  const uid = await ensureReadyUid();
  const pid = String(playlistId);
  const trackDocId = makeTrackDocId(sourceId);
  const plRef = doc(db, "users", uid, "playlists", pid);
  const trackRef = doc(db, "users", uid, "playlists", pid, "tracks", trackDocId);

  const tracksSnap = await getDocs(
    query(
      collection(db, "users", uid, "playlists", pid, "tracks"),
      where("ownerId", "==", uid),
      limit(200)
    )
  );
  const remaining = tracksSnap.docs
    .filter((d) => d.id !== trackDocId)
    .map(cloudTrackDocToAppTrack)
    .sort((a, b) => (a._position !== b._position ? a._position - b._position : a._addedAtMs - b._addedAtMs));

  const nextCount = Math.min(10000, remaining.length);
  const nextCover = clampStr(remaining.find((t) => t.thumbnail_url)?.thumbnail_url || "", 500, "");

  const batch = writeBatch(db);
  batch.delete(trackRef);
  batch.update(plRef, {
    coverUrl: nextCover,
    trackCount: nextCount,
    updatedAt: serverTimestamp(),
  });
  await batch.commit();
}

async function deletePlaylist(playlistId) {
  const uid = await ensureReadyUid();
  const pid = String(playlistId);
  const plRef = doc(db, "users", uid, "playlists", pid);
  const tracksSnap = await getDocs(
    query(
      collection(db, "users", uid, "playlists", pid, "tracks"),
      where("ownerId", "==", uid),
      limit(200)
    )
  );

  const batch = writeBatch(db);
  for (const trackDoc of tracksSnap.docs) {
    batch.delete(trackDoc.ref);
  }
  batch.delete(plRef);
  await batch.commit();
}

async function recordRecentTrack(track) {
  if (!currentUser) return false;
  const uid = await ensureReadyUid();
  const fields = buildCloudTrackFields(track);
  if (!fields) return false;

  const trackDocId = makeTrackDocId(fields.sourceId);
  const recentRef = doc(db, "users", uid, "recentTracks", trackDocId);
  await setDoc(recentRef, {
    ownerId: uid,
    sourceId: fields.sourceId,
    platform: fields.platform,
    title: fields.title,
    artist: fields.artist,
    durationSecs: fields.durationSecs,
    thumbnailUrl: fields.thumbnailUrl,
    videoId: fields.videoId,
    audiusId: fields.audiusId,
    playedAt: serverTimestamp(),
  });
  return true;
}

let activeAuthSessionId = null;

async function signInWithGoogle(onAuthUrl = null) {
  const tauriInvoke = window.__TAURI__?.core?.invoke;
  if (tauriInvoke) {
    const started = await tauriInvoke("begin_google_auth");
    if (!started || !started.session_id) {
      throw new Error("Could not start Google Sign-In session");
    }
    activeAuthSessionId = started.session_id;
    if (typeof onAuthUrl === "function" && started.auth_url) {
      onAuthUrl(started.auth_url);
    }
    try {
      const tokens = await tauriInvoke("wait_google_auth", { sessionId: started.session_id });
      if (!tokens || (!tokens.id_token && !tokens.access_token)) {
        throw new Error("No Google sign-in credentials returned");
      }
      const credential = GoogleAuthProvider.credential(
        tokens.id_token || null,
        tokens.access_token || null
      );

      // On Android, Chrome is still in the foreground when the localhost callback fires.
      // Wait for GlassWave to return to the foreground so Android's background network
      // restriction doesn't block Firebase's token exchange (auth/network-request-failed).
      if (typeof document !== "undefined" && document.hidden) {
        await new Promise((resolve) => {
          let done = false;
          const finish = () => {
            if (done) return;
            done = true;
            document.removeEventListener("visibilitychange", onVis);
            window.removeEventListener("focus", finish);
            clearTimeout(timer);
            setTimeout(resolve, 350);
          };
          const onVis = () => {
            if (!document.hidden) finish();
          };
          const timer = setTimeout(finish, 12000);
          document.addEventListener("visibilitychange", onVis);
          window.addEventListener("focus", finish);
        });
      }

      let lastErr = null;
      for (let attempt = 0; attempt < 4; attempt++) {
        try {
          const res = await signInWithCredential(auth, credential);
          return res.user;
        } catch (err) {
          lastErr = err;
          if (err?.code !== "auth/network-request-failed" || attempt === 3) {
            throw err;
          }
          await new Promise((r) => setTimeout(r, 700 * (attempt + 1)));
        }
      }
      throw lastErr;
    } finally {
      if (activeAuthSessionId === started.session_id) {
        activeAuthSessionId = null;
      }
    }
  }

  const provider = new GoogleAuthProvider();
  provider.setCustomParameters({ prompt: "select_account" });
  const res = await signInWithPopup(auth, provider);
  return res.user;
}

async function cancelSignIn() {
  const tauriInvoke = window.__TAURI__?.core?.invoke;
  if (tauriInvoke && activeAuthSessionId) {
    const sid = activeAuthSessionId;
    activeAuthSessionId = null;
    await tauriInvoke("cancel_google_auth", { sessionId: sid }).catch(() => {});
  }
}

async function signOut() {
  stopAllListeners();
  await firebaseSignOut(auth);
}

function init(cbs = {}) {
  Object.assign(callbacks, cbs);
  onAuthStateChanged(auth, async (user) => {
    currentUser = user || null;
    if (!user) {
      profileReadyPromise = null;
      stopAllListeners();
      callbacks.onAuthChange?.(null);
      return;
    }

    profileReadyPromise = ensureUserProfile(user).catch((err) => {
      console.error("Failed to ensure user profile:", err);
      callbacks.onError?.(`Profile sync warning: ${err.message || err}`);
    });
    await profileReadyPromise;

    if (!currentUser || currentUser.uid !== user.uid) return;
    callbacks.onAuthChange?.({
      uid: user.uid,
      displayName: user.displayName || user.email?.split("@")[0] || "GlassWave User",
      email: user.email || "",
      photoURL: user.photoURL || "",
    });
    startCoreListeners(user.uid);
  });
}

window.GlassWaveCloud = {
  init,
  isSignedIn: () => Boolean(currentUser),
  getUser: () =>
    currentUser
      ? {
          uid: currentUser.uid,
          displayName: currentUser.displayName || currentUser.email?.split("@")[0] || "GlassWave User",
          email: currentUser.email || "",
          photoURL: currentUser.photoURL || "",
        }
      : null,
  makeTrackDocId,
  signInWithGoogle,
  cancelSignIn,
  signOut,
  subscribePlaylistTracks,
  unsubscribePlaylistTracks: () => subscribePlaylistTracks(null),
  createPlaylist,
  renamePlaylist,
  deletePlaylist,
  addTrackToPlaylist,
  removeTrackFromPlaylist,
  recordRecentTrack,
};

window.dispatchEvent(new Event("glasswave-cloud-ready"));
