use crate::models::GoogleAuthTokens;
use serde::Deserialize;
use std::collections::HashMap;
use std::fs::File;
use std::io::{Read, Seek, SeekFrom};
use std::path::Path;
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::{Arc, Condvar, Mutex};
use std::thread;
use std::time::{Duration, Instant};
use tiny_http::{Header, Method, Response, Server, StatusCode};

const HEAD_PREBUFFER_BYTES: usize = 262_144; // 256 KB instant-start RAM buffer
const CDN_CHUNK_BYTES: u64 = 1_048_576; // 1 MB fast CDN burst requests (streamed out in 16 KB slices)
const VIDEO_CHUNK_BYTES: u64 = 2_097_152; // 2 MB streaming chunks for blurred background video
const STREAM_SLICE_BYTES: usize = 16_384; // 16 KB incremental publish granularity
const MAX_FULL_CACHE_BYTES: u64 = 32 * 1024 * 1024; // Cache full tracks up to 32 MB in RAM for <1 ms seeking
const MAX_FULL_CACHED_TRACKS: usize = 3;

static ACTIVE_CACHE_GEN: AtomicU64 = AtomicU64::new(0);

#[derive(Debug, Clone)]
pub struct HeadChunk {
    pub data: Arc<Vec<u8>>,
    pub total_len: u64,
    pub content_type: String,
}

#[derive(Debug)]
pub struct ProgressiveState {
    pub data: Vec<u8>,
    pub final_data: Option<Arc<Vec<u8>>>,
    pub total_len: Option<u64>,
    pub content_type: String,
    pub done: bool,
    pub failed: bool,
}

struct ProgressiveReader {
    prog: ProgressiveCache,
    pos: usize,
    end_exclusive: usize,
}

impl Read for ProgressiveReader {
    fn read(&mut self, out: &mut [u8]) -> std::io::Result<usize> {
        if self.pos >= self.end_exclusive || out.is_empty() {
            return Ok(0);
        }
        let (lk, cv) = &*self.prog;
        let deadline = Instant::now() + Duration::from_secs(18);
        let mut st = lk
            .lock()
            .unwrap_or_else(|poisoned| poisoned.into_inner());
        loop {
            let slice: &[u8] = if let Some(ref full) = st.final_data {
                full.as_slice()
            } else {
                st.data.as_slice()
            };

            if self.pos < slice.len() {
                let avail_end = slice.len().min(self.end_exclusive);
                let to_copy = (avail_end - self.pos).min(out.len());
                out[..to_copy].copy_from_slice(&slice[self.pos..self.pos + to_copy]);
                self.pos += to_copy;
                return Ok(to_copy);
            }

            if st.done {
                return Ok(0);
            }
            if st.failed {
                return Err(std::io::Error::new(
                    std::io::ErrorKind::UnexpectedEof,
                    "upstream stream failed",
                ));
            }

            let Some(rem) = deadline.checked_duration_since(Instant::now()) else {
                return Err(std::io::Error::new(
                    std::io::ErrorKind::TimedOut,
                    "progressive audio buffer timed out",
                ));
            };
            let (ng, wr) = cv
                .wait_timeout(st, rem)
                .unwrap_or_else(|poisoned| poisoned.into_inner());
            st = ng;
            if wr.timed_out() {
                return Err(std::io::Error::new(
                    std::io::ErrorKind::TimedOut,
                    "progressive audio buffer timed out",
                ));
            }
        }
    }
}

pub type ProgressiveCache = Arc<(Mutex<ProgressiveState>, Condvar)>;

#[derive(Debug, Clone)]
pub struct FullAudioCache {
    pub data: Arc<Vec<u8>>,
    pub content_type: String,
    pub cached_at: Instant,
}

#[derive(Debug, Clone)]
pub struct UpstreamEntry {
    pub stream_url: String,
    pub content_type: Option<String>,
    pub http_headers: HashMap<String, String>,
    pub head_chunk: Option<HeadChunk>,
    pub progressive: Option<ProgressiveCache>,
    pub full_audio: Option<FullAudioCache>,
    pub expires_at: Instant,
}

pub type StreamRegistry = Arc<Mutex<HashMap<String, UpstreamEntry>>>;
pub type AuthSlot = Arc<(Mutex<Option<Result<GoogleAuthTokens, String>>>, Condvar)>;
pub type AuthBroker = Arc<Mutex<HashMap<String, AuthSlot>>>;

static AUTH_SESSION_SEQ: AtomicU64 = AtomicU64::new(1);

pub fn new_stream_registry() -> StreamRegistry {
    Arc::new(Mutex::new(HashMap::new()))
}

pub fn new_auth_broker() -> AuthBroker {
    Arc::new(Mutex::new(HashMap::new()))
}

pub fn create_auth_session(broker: &AuthBroker) -> Result<(String, AuthSlot), String> {
    let seq = AUTH_SESSION_SEQ.fetch_add(1, Ordering::SeqCst);
    let ts = std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .map(|d| d.as_millis())
        .unwrap_or(0);
    let session_id = format!("gw_{ts:x}_{seq:x}");
    let slot: AuthSlot = Arc::new((Mutex::new(None), Condvar::new()));

    let mut map = broker
        .lock()
        .map_err(|_| "Auth broker lock error".to_string())?;
    for (_, old_slot) in map.drain() {
        let (lock, cvar) = &*old_slot;
        if let Ok(mut guard) = lock.lock() {
            if guard.is_none() {
                *guard = Some(Err("Sign-in superseded by a newer request".to_string()));
                cvar.notify_all();
            }
        }
    }
    map.insert(session_id.clone(), slot.clone());
    Ok((session_id, slot))
}

pub fn get_auth_slot(broker: &AuthBroker, session_id: &str) -> Option<AuthSlot> {
    broker.lock().ok().and_then(|m| m.get(session_id).cloned())
}

pub fn remove_auth_session(broker: &AuthBroker, session_id: &str) {
    if let Ok(mut map) = broker.lock() {
        map.remove(session_id);
    }
}

pub fn cancel_auth_session(broker: &AuthBroker, session_id: &str) {
    complete_auth_session(broker, session_id, Err("Sign-in cancelled".to_string()));
}

fn complete_auth_session(
    broker: &AuthBroker,
    session_id: &str,
    result: Result<GoogleAuthTokens, String>,
) -> bool {
    let slot = broker.lock().ok().and_then(|mut m| m.remove(session_id));
    if let Some(slot) = slot {
        let (lock, cvar) = &*slot;
        if let Ok(mut guard) = lock.lock() {
            *guard = Some(result);
            cvar.notify_all();
        }
        true
    } else {
        false
    }
}

#[derive(Debug, Deserialize)]
struct AuthCallbackPayload {
    session: String,
    #[serde(rename = "idToken")]
    id_token: Option<String>,
    #[serde(rename = "accessToken")]
    access_token: Option<String>,
    error: Option<String>,
}

pub fn create_agent() -> ureq::Agent {
    ureq::AgentBuilder::new()
        .timeout_connect(Duration::from_secs(8))
        .timeout_read(Duration::from_secs(15))
        .build()
}

pub fn put_upstream(
    registry: &StreamRegistry,
    source_id: &str,
    stream_url: String,
    content_type: Option<String>,
    http_headers: HashMap<String, String>,
) {
    if let Ok(mut map) = registry.lock() {
        let existing_full = map
            .get(source_id)
            .and_then(|e| e.full_audio.clone());
        map.insert(
            source_id.to_string(),
            UpstreamEntry {
                stream_url,
                content_type,
                http_headers,
                head_chunk: None,
                progressive: None,
                full_audio: existing_full,
                expires_at: Instant::now() + Duration::from_secs(45 * 60),
            },
        );
    }
}

pub fn get_upstream(registry: &StreamRegistry, source_id: &str) -> Option<UpstreamEntry> {
    let map = registry.lock().ok()?;
    let entry = map.get(source_id)?;
    if entry.expires_at > Instant::now() {
        Some(entry.clone())
    } else {
        None
    }
}

pub fn invalidate_upstream(registry: &StreamRegistry, source_id: &str) {
    if let Ok(mut map) = registry.lock() {
        map.remove(source_id);
        map.remove(&format!("video::{source_id}"));
    }
}

fn fetch_upstream_range(
    agent: &ureq::Agent,
    url: &str,
    headers: &HashMap<String, String>,
    range: Option<&str>,
) -> Result<ureq::Response, ureq::Error> {
    let build_and_call = |ag: &ureq::Agent| {
        let mut req = ag.get(url);
        for (k, v) in headers {
            let lower = k.to_ascii_lowercase();
            if lower == "range" || lower == "host" || lower == "accept-encoding" {
                continue;
            }
            req = req.set(k, v);
        }
        if let Some(r) = range {
            req = req.set("Range", r);
        }
        req.call()
    };

    match build_and_call(agent) {
        Ok(r) => Ok(r),
        Err(ureq::Error::Status(code, resp)) if code < 500 => Err(ureq::Error::Status(code, resp)),
        Err(first_err) => {
            // Retry with a fresh non-pooled agent so dead keep-alive sockets never cause 502s
            let mut last_err = first_err;
            for delay_ms in [150u64, 420u64] {
                thread::sleep(Duration::from_millis(delay_ms));
                let fresh = create_agent();
                match build_and_call(&fresh) {
                    Ok(r) => return Ok(r),
                    Err(ureq::Error::Status(code, resp)) if code < 500 => {
                        return Err(ureq::Error::Status(code, resp));
                    }
                    Err(e) => last_err = e,
                }
            }
            Err(last_err)
        }
    }
}

/// Pre-buffers the first 384 KB of a prefetched track into RAM so switching to it
/// starts audio playback in <1 ms with zero CDN TLS handshake delay.
pub fn warm_head_chunk(agent: &ureq::Agent, registry: &StreamRegistry, source_id: &str) {
    let Some(entry) = get_upstream(registry, source_id) else {
        return;
    };
    if entry.head_chunk.is_some() || entry.full_audio.is_some() {
        return;
    }

    let range_val = format!("bytes=0-{}", HEAD_PREBUFFER_BYTES - 1);
    let mut req = agent.get(&entry.stream_url);
    for (k, v) in &entry.http_headers {
        let lower = k.to_ascii_lowercase();
        if lower == "range" || lower == "host" || lower == "accept-encoding" {
            continue;
        }
        req = req.set(k, v);
    }
    req = req.set("Range", &range_val);

    let Ok(resp) = req.call() else {
        return;
    };
    let status = resp.status();
    if status != 206 && status != 200 {
        return;
    }

    let total_len = resp
        .header("Content-Range")
        .and_then(|cr| cr.rsplit_once('/'))
        .and_then(|(_, tot)| tot.trim().parse::<u64>().ok())
        .or_else(|| {
            if status == 200 {
                resp.header("Content-Length")
                    .and_then(|s| s.parse::<u64>().ok())
            } else {
                None
            }
        });

    let Some(total_len) = total_len else {
        return;
    };

    let content_type = resp
        .header("Content-Type")
        .map(|s| s.to_string())
        .or(entry.content_type)
        .unwrap_or_else(|| "audio/mp4".to_string());

    let mut buf = Vec::with_capacity(HEAD_PREBUFFER_BYTES.min(total_len as usize));
    if resp
        .into_reader()
        .take(HEAD_PREBUFFER_BYTES as u64)
        .read_to_end(&mut buf)
        .is_err()
        || buf.is_empty()
    {
        return;
    }

    if let Ok(mut map) = registry.lock() {
        if let Some(existing) = map.get_mut(source_id) {
            existing.head_chunk = Some(HeadChunk {
                data: Arc::new(buf),
                total_len,
                content_type,
            });
        }
    }
}

/// Downloads the actively playing track into a shared progressive RAM buffer in bounded chunks.
/// Each completed chunk is immediately readable by `<audio>` via `handle_proxy` (eliminating
/// duplicate competing CDN downloads and mid-song stalls) and promotes into `full_audio` on completion.
pub fn cache_full_track_async(agent: ureq::Agent, registry: StreamRegistry, source_id: String) {
    let my_gen = ACTIVE_CACHE_GEN.fetch_add(1, Ordering::SeqCst) + 1;

    // Set up progressive cache synchronously BEFORE spawning so the very first `<audio>` Range
    // request shares this exact download instead of racing with a duplicate connection.
    let prog_opt: Option<(UpstreamEntry, ProgressiveCache)> = {
        let Ok(mut map) = registry.lock() else {
            return;
        };
        // Mark any previous progressive cache on other tracks as stopped
        for (k, v) in map.iter_mut() {
            if k != &source_id {
                if let Some(prev) = v.progressive.take() {
                    let (lk, cv) = &*prev;
                    if let Ok(mut st) = lk.lock() {
                        if !st.done {
                            st.failed = true;
                        }
                        cv.notify_all();
                    }
                }
            }
        }
        let Some(existing) = map.get_mut(&source_id) else {
            return;
        };
        if existing.full_audio.is_some() || existing.expires_at <= Instant::now() {
            return;
        }
        if let Some(ref existing_prog) = existing.progressive {
            let (lk, _) = &**existing_prog;
            if let Ok(st) = lk.lock() {
                if !st.failed && !st.done {
                    return;
                }
            }
        }

        let init_total = existing.head_chunk.as_ref().map(|h| h.total_len);
        if let Some(tot) = init_total {
            if tot == 0 || tot > MAX_FULL_CACHE_BYTES {
                return;
            }
        }
        let init_ct = existing
            .head_chunk
            .as_ref()
            .map(|h| h.content_type.clone())
            .or_else(|| existing.content_type.clone())
            .unwrap_or_else(|| "audio/mp4".to_string());
        let mut init_data = Vec::new();
        if let Some(ref hc) = existing.head_chunk {
            init_data.extend_from_slice(&hc.data);
        }

        let prog: ProgressiveCache = Arc::new((
            Mutex::new(ProgressiveState {
                data: init_data,
                final_data: None,
                total_len: init_total,
                content_type: init_ct,
                done: false,
                failed: false,
            }),
            Condvar::new(),
        ));
        existing.progressive = Some(prog.clone());
        Some((existing.clone(), prog))
    };

    let Some((entry, prog)) = prog_opt else {
        return;
    };

    thread::spawn(move || {
        let mark_failed = |p: &ProgressiveCache| {
            let (lk, cv) = &**p;
            if let Ok(mut st) = lk.lock() {
                if !st.done {
                    st.failed = true;
                }
                cv.notify_all();
            }
        };

        let mut total_len: Option<u64> = {
            let (lk, _) = &*prog;
            lk.lock().ok().and_then(|s| s.total_len)
        };
        let mut current_len: u64 = {
            let (lk, _) = &*prog;
            lk.lock().ok().map(|s| s.data.len() as u64).unwrap_or(0)
        };

        let mut consecutive_failures: u8 = 0;
        let mut read_buf = [0u8; STREAM_SLICE_BYTES];

        loop {
            if ACTIVE_CACHE_GEN.load(Ordering::Relaxed) != my_gen {
                mark_failed(&prog);
                return;
            }
            if let Some(tot) = total_len {
                if current_len >= tot {
                    break;
                }
            }

            let start = current_len;
            let end = match total_len {
                Some(tot) => (start + CDN_CHUNK_BYTES - 1).min(tot.saturating_sub(1)),
                None => start + CDN_CHUNK_BYTES - 1,
            };
            let range_val = format!("bytes={start}-{end}");

            let call_agent = if consecutive_failures == 0 {
                agent.clone()
            } else {
                thread::sleep(Duration::from_millis(180 * consecutive_failures as u64));
                create_agent()
            };

            let Ok(resp) = fetch_upstream_range(
                &call_agent,
                &entry.stream_url,
                &entry.http_headers,
                Some(&range_val),
            ) else {
                consecutive_failures += 1;
                if consecutive_failures >= 4 {
                    mark_failed(&prog);
                    return;
                }
                continue;
            };

            let status = resp.status();
            if status != 206 && status != 200 {
                mark_failed(&prog);
                return;
            }
            if status == 200 && start > 0 {
                mark_failed(&prog);
                return;
            }

            let ct_header = resp.header("Content-Type").map(|s| s.to_string());

            if total_len.is_none() {
                let parsed_tot = resp
                    .header("Content-Range")
                    .and_then(|cr| cr.rsplit_once('/'))
                    .and_then(|(_, tot)| tot.trim().parse::<u64>().ok())
                    .or_else(|| {
                        if status == 200 {
                            resp.header("Content-Length")
                                .and_then(|s| s.parse::<u64>().ok())
                        } else {
                            None
                        }
                    });
                let Some(tot) = parsed_tot else {
                    mark_failed(&prog);
                    return;
                };
                if tot == 0 || tot > MAX_FULL_CACHE_BYTES {
                    mark_failed(&prog);
                    return;
                }
                total_len = Some(tot);
                // Publish total_len immediately so ProgressiveReader can start streaming right away
                let (lk, cv) = &*prog;
                if let Ok(mut st) = lk.lock() {
                    if let Some(ref ct) = ct_header {
                        st.content_type = ct.clone();
                    }
                    st.total_len = Some(tot);
                    let additional = (tot as usize).saturating_sub(st.data.len());
                    st.data.reserve(additional);
                    cv.notify_all();
                }
            } else if let Some(ref ct) = ct_header {
                let (lk, _) = &*prog;
                if let Ok(mut st) = lk.lock() {
                    st.content_type = ct.clone();
                }
            }

            let max_chunk_bytes = if status == 200 {
                MAX_FULL_CACHE_BYTES.saturating_sub(current_len)
            } else {
                end.saturating_sub(start) + 1
            };

            let mut reader = resp.into_reader().take(max_chunk_bytes);
            let mut got_bytes: u64 = 0;

            loop {
                if ACTIVE_CACHE_GEN.load(Ordering::Relaxed) != my_gen {
                    mark_failed(&prog);
                    return;
                }
                match reader.read(&mut read_buf) {
                    Ok(0) => break,
                    Ok(n) => {
                        if current_len + n as u64 > MAX_FULL_CACHE_BYTES {
                            mark_failed(&prog);
                            return;
                        }
                        let (lk, cv) = &*prog;
                        if let Ok(mut st) = lk.lock() {
                            st.data.extend_from_slice(&read_buf[..n]);
                            current_len = st.data.len() as u64;
                            cv.notify_all();
                        } else {
                            mark_failed(&prog);
                            return;
                        }
                        got_bytes += n as u64;
                    }
                    Err(_) => {
                        // Partial chunk drop: keep everything already published & resume from `current_len`
                        break;
                    }
                }
            }

            if got_bytes > 0 {
                consecutive_failures = 0;
            } else {
                consecutive_failures += 1;
                if consecutive_failures >= 4 {
                    mark_failed(&prog);
                    return;
                }
            }

            if status == 200 {
                break;
            }
        }

        if ACTIVE_CACHE_GEN.load(Ordering::Relaxed) != my_gen {
            mark_failed(&prog);
            return;
        }
        let Some(tot) = total_len else {
            mark_failed(&prog);
            return;
        };

        // Finalize progressive cache and promote into full_audio while keeping final_data accessible
        // to any active ProgressiveReader still draining the stream.
        let final_arc_and_ct: Option<(Arc<Vec<u8>>, String)> = {
            let (lk, cv) = &*prog;
            if let Ok(mut st) = lk.lock() {
                if st.data.len() as u64 == tot {
                    let arc = Arc::new(std::mem::take(&mut st.data));
                    st.final_data = Some(arc.clone());
                    st.done = true;
                    cv.notify_all();
                    Some((arc, st.content_type.clone()))
                } else {
                    st.failed = true;
                    cv.notify_all();
                    None
                }
            } else {
                None
            }
        };

        let Some((final_arc, final_ct)) = final_arc_and_ct else {
            return;
        };

        if let Ok(mut map) = registry.lock() {
            if let Some(existing) = map.get_mut(&source_id) {
                existing.full_audio = Some(FullAudioCache {
                    data: final_arc,
                    content_type: final_ct,
                    cached_at: Instant::now(),
                });
                existing.progressive = None;
            }

            let mut cached_keys: Vec<(String, Instant)> = map
                .iter()
                .filter_map(|(k, v)| v.full_audio.as_ref().map(|fa| (k.clone(), fa.cached_at)))
                .collect();
            if cached_keys.len() > MAX_FULL_CACHED_TRACKS {
                cached_keys.sort_by_key(|(_, ts)| *ts);
                let to_evict = cached_keys.len() - MAX_FULL_CACHED_TRACKS;
                for (old_key, _) in cached_keys.into_iter().take(to_evict) {
                    if old_key != source_id {
                        if let Some(item) = map.get_mut(&old_key) {
                            item.full_audio = None;
                        }
                    }
                }
            }
        }
    });
}

/// Starts a tiny localhost Range-aware HTTP server with CORS enabled,
/// pooled HTTP keep-alive connections for instant remote & local streaming,
/// and a localhost OAuth loopback helper for Google Sign-In.
pub fn start_audio_server(
    registry: StreamRegistry,
    agent: ureq::Agent,
    auth_broker: AuthBroker,
) -> u16 {
    let server = Server::http("127.0.0.1:0").expect("Failed to bind local audio server");
    let port = server
        .server_addr()
        .to_ip()
        .expect("Local server IP")
        .port();

    thread::spawn(move || {
        for request in server.incoming_requests() {
            let reg = registry.clone();
            let ag = agent.clone();
            let auth = auth_broker.clone();
            thread::spawn(move || handle_request(request, reg, ag, auth));
        }
    });

    port
}

fn handle_request(
    mut request: tiny_http::Request,
    registry: StreamRegistry,
    agent: ureq::Agent,
    auth_broker: AuthBroker,
) {
    let cors = Header::from_bytes(&b"Access-Control-Allow-Origin"[..], &b"*"[..]).unwrap();

    if request.method() == &Method::Options {
        let resp = Response::empty(StatusCode(204))
            .with_header(cors)
            .with_header(
                Header::from_bytes(&b"Access-Control-Allow-Methods"[..], &b"GET, POST, OPTIONS"[..])
                    .unwrap(),
            )
            .with_header(
                Header::from_bytes(
                    &b"Access-Control-Allow-Headers"[..],
                    &b"Content-Type, Range"[..],
                )
                .unwrap(),
            );
        let _ = request.respond(resp);
        return;
    }

    let url = request.url().to_string();

    if request.method() == &Method::Get && (url == "/auth" || url.starts_with("/auth?")) {
        let ct = Header::from_bytes(
            &b"Content-Type"[..],
            &b"text/html; charset=utf-8"[..],
        )
        .unwrap();
        let resp = Response::from_string(GOOGLE_AUTH_HTML)
            .with_status_code(StatusCode(200))
            .with_header(ct)
            .with_header(cors);
        let _ = request.respond(resp);
        return;
    }

    if request.method() == &Method::Post && url.starts_with("/auth/callback") {
        let mut body = String::new();
        let _ = request.as_reader().take(65_536).read_to_string(&mut body);
        match serde_json::from_str::<AuthCallbackPayload>(&body) {
            Ok(payload) => {
                let res = if let Some(err_msg) = payload.error.filter(|e| !e.trim().is_empty()) {
                    Err(err_msg)
                } else if payload.id_token.is_none() && payload.access_token.is_none() {
                    Err("Google Sign-In did not return a credential token".to_string())
                } else {
                    Ok(GoogleAuthTokens {
                        id_token: payload.id_token,
                        access_token: payload.access_token,
                    })
                };
                complete_auth_session(&auth_broker, &payload.session, res);
                let _ = request.respond(
                    Response::from_string(r#"{"ok":true}"#)
                        .with_status_code(StatusCode(200))
                        .with_header(cors),
                );
            }
            Err(_) => {
                let _ = request.respond(
                    Response::from_string(r#"{"ok":false}"#)
                        .with_status_code(StatusCode(400))
                        .with_header(cors),
                );
            }
        }
        return;
    }

    if let Some(raw_q) = url.split_once("/proxy?id=").map(|(_, q)| q) {
        let encoded_id = raw_q.split('&').next().unwrap_or(raw_q);
        let Ok(source_id) = urlencoding::decode(encoded_id) else {
            let _ = request.respond(
                Response::from_string("Bad id")
                    .with_status_code(400)
                    .with_header(cors),
            );
            return;
        };
        handle_proxy(request, &registry, &agent, source_id.as_ref(), cors);
        return;
    }

    if let Some(raw_q) = url.split_once("/stream?path=").map(|(_, q)| q) {
        let encoded_path = raw_q.split('&').next().unwrap_or(raw_q);
        let Ok(decoded_path) = urlencoding::decode(encoded_path) else {
            let _ = request.respond(
                Response::from_string("Bad path")
                    .with_status_code(400)
                    .with_header(cors),
            );
            return;
        };
        handle_local_file(request, Path::new(decoded_path.as_ref()), cors);
        return;
    }

    let _ = request.respond(
        Response::from_string("Not found")
            .with_status_code(404)
            .with_header(cors),
    );
}

fn respond_ram_slice(
    request: tiny_http::Request,
    data: &[u8],
    total_len: u64,
    content_type: &str,
    range_header: Option<&str>,
    cors: Header,
) {
    let cache_hdr =
        Header::from_bytes(&b"Cache-Control"[..], &b"private, max-age=3600"[..]).unwrap();
    let accept_ranges = Header::from_bytes(&b"Accept-Ranges"[..], &b"bytes"[..]).unwrap();

    if let Some(range_val) = range_header {
        if let Some((start, end)) = parse_range(range_val, total_len) {
            let avail = data.len() as u64;
            if start < avail {
                let serve_end = end.min(avail - 1);
                let slice = data[(start as usize)..=(serve_end as usize)].to_vec();
                let cr_val = format!("bytes {start}-{serve_end}/{total_len}");
                let mut resp = Response::from_data(slice)
                    .with_status_code(StatusCode(206))
                    .with_header(cors)
                    .with_header(accept_ranges)
                    .with_header(cache_hdr);
                if let Ok(h) = Header::from_bytes(&b"Content-Type"[..], content_type.as_bytes()) {
                    resp = resp.with_header(h);
                }
                if let Ok(h) = Header::from_bytes(&b"Content-Range"[..], cr_val.as_bytes()) {
                    resp = resp.with_header(h);
                }
                let _ = request.respond(resp);
                return;
            }
        }
        let cr_val = format!("bytes */{total_len}");
        let mut resp = Response::empty(StatusCode(416))
            .with_header(cors)
            .with_header(accept_ranges);
        if let Ok(h) = Header::from_bytes(&b"Content-Range"[..], cr_val.as_bytes()) {
            resp = resp.with_header(h);
        }
        let _ = request.respond(resp);
        return;
    }

    let mut resp = Response::from_data(data.to_vec())
        .with_status_code(StatusCode(200))
        .with_header(cors)
        .with_header(accept_ranges)
        .with_header(cache_hdr);
    if let Ok(h) = Header::from_bytes(&b"Content-Type"[..], content_type.as_bytes()) {
        resp = resp.with_header(h);
    }
    let _ = request.respond(resp);
}

fn build_bounded_range(range_val: &str, known_total: Option<u64>, chunk_size: u64) -> Option<String> {
    let spec = range_val.strip_prefix("bytes=")?;
    let (start_s, end_s) = spec.split_once('-')?;
    if !end_s.is_empty() || start_s.is_empty() {
        return None;
    }
    let start: u64 = start_s.parse().ok()?;
    let chunk_end = match known_total {
        Some(tot) if start < tot => (start + chunk_size - 1).min(tot - 1),
        Some(_) => return None,
        None => start + chunk_size - 1,
    };
    Some(format!("bytes={start}-{chunk_end}"))
}

fn handle_proxy(
    request: tiny_http::Request,
    registry: &StreamRegistry,
    agent: &ureq::Agent,
    source_id: &str,
    cors: Header,
) {
    let Some(entry) = get_upstream(registry, source_id) else {
        let _ = request.respond(
            Response::from_string("Stream expired or not prepared")
                .with_status_code(404)
                .with_header(cors),
        );
        return;
    };

    let range_header = request
        .headers()
        .iter()
        .find(|h| h.field.equiv("Range"))
        .map(|h| h.value.as_str().to_string());

    // 1. Instant <1 ms RAM fast-path for ANY seek offset once full track is cached
    if let Some(ref fa) = entry.full_audio {
        respond_ram_slice(
            request,
            &fa.data,
            fa.data.len() as u64,
            &fa.content_type,
            range_header.as_deref(),
            cors,
        );
        return;
    }

    // 2. Continuous ProgressiveReader fast-path: returns ONE unbroken HTTP 206/200 stream
    //    backed by the active 16 KB incremental RAM downloader — zero chunk-boundary EOFs,
    //    zero competing CDN connections, and zero mid-song freezes.
    if let Some(ref prog) = entry.progressive {
        enum ProgDecision {
            Stream {
                start: u64,
                end: u64,
                total: u64,
                is_partial: bool,
                content_type: String,
            },
            OutOfRange(u64),
            Miss,
        }

        let req_start_opt = range_header
            .as_deref()
            .and_then(|r| r.strip_prefix("bytes="))
            .and_then(|s| s.split('-').next())
            .and_then(|s| s.parse::<u64>().ok());

        let decision = {
            let (lk, cv) = &**prog;
            let deadline = Instant::now() + Duration::from_secs(8);
            if let Ok(mut st) = lk.lock() {
                // Wait briefly ONLY for initial Content-Range / total_len header
                while !st.done && !st.failed && st.total_len.is_none() {
                    let Some(rem) = deadline.checked_duration_since(Instant::now()) else {
                        break;
                    };
                    let (ng, wr) = cv
                        .wait_timeout(st, rem)
                        .unwrap_or_else(|poisoned| poisoned.into_inner());
                    st = ng;
                    if wr.timed_out() {
                        break;
                    }
                }

                if let Some(tot) = st.total_len {
                    let avail = if let Some(ref full) = st.final_data {
                        full.len() as u64
                    } else {
                        st.data.len() as u64
                    };

                    if let Some(ref range_val) = range_header {
                        if let Some((s, e)) = parse_range(range_val, tot) {
                            // Use continuous progressive stream if already downloaded, done,
                            // or within 384 KB of the active download frontier.
                            let near_frontier = st.done
                                || (!st.failed && s <= avail.saturating_add(393_216));
                            if near_frontier {
                                ProgDecision::Stream {
                                    start: s,
                                    end: e,
                                    total: tot,
                                    is_partial: true,
                                    content_type: st.content_type.clone(),
                                }
                            } else {
                                ProgDecision::Miss
                            }
                        } else if req_start_opt.is_some() {
                            ProgDecision::OutOfRange(tot)
                        } else {
                            ProgDecision::Miss
                        }
                    } else if !st.failed || st.done {
                        ProgDecision::Stream {
                            start: 0,
                            end: tot.saturating_sub(1),
                            total: tot,
                            is_partial: false,
                            content_type: st.content_type.clone(),
                        }
                    } else {
                        ProgDecision::Miss
                    }
                } else {
                    ProgDecision::Miss
                }
            } else {
                ProgDecision::Miss
            }
        };

        match decision {
            ProgDecision::Stream {
                start,
                end,
                total,
                is_partial,
                content_type,
            } => {
                let len = (end - start + 1) as usize;
                let reader = ProgressiveReader {
                    prog: prog.clone(),
                    pos: start as usize,
                    end_exclusive: (end + 1) as usize,
                };
                let mut headers = vec![
                    cors,
                    Header::from_bytes(&b"Accept-Ranges"[..], &b"bytes"[..]).unwrap(),
                    Header::from_bytes(&b"Cache-Control"[..], &b"private, max-age=3600"[..])
                        .unwrap(),
                ];
                if let Ok(h) = Header::from_bytes(&b"Content-Type"[..], content_type.as_bytes()) {
                    headers.push(h);
                }
                let status_code = if is_partial {
                    let cr_val = format!("bytes {start}-{end}/{total}");
                    if let Ok(h) = Header::from_bytes(&b"Content-Range"[..], cr_val.as_bytes()) {
                        headers.push(h);
                    }
                    StatusCode(206)
                } else {
                    StatusCode(200)
                };
                let resp = Response::new(status_code, headers, reader, Some(len), None);
                let _ = request.respond(resp);
                return;
            }
            ProgDecision::OutOfRange(tot) => {
                let cr_val = format!("bytes */{tot}");
                let mut resp = Response::empty(StatusCode(416))
                    .with_header(cors)
                    .with_header(Header::from_bytes(&b"Accept-Ranges"[..], &b"bytes"[..]).unwrap());
                if let Ok(h) = Header::from_bytes(&b"Content-Range"[..], cr_val.as_bytes()) {
                    resp = resp.with_header(h);
                }
                let _ = request.respond(resp);
                return;
            }
            ProgDecision::Miss => {}
        }
    }

    // 3. Instant RAM fast-path for initial range requests when head_chunk is pre-buffered
    if let (Some(ref hc), Some(ref range_val)) = (&entry.head_chunk, &range_header) {
        if let Some((start, _)) = parse_range(range_val, hc.total_len) {
            if start < hc.data.len() as u64 {
                respond_ram_slice(
                    request,
                    &hc.data,
                    hc.total_len,
                    &hc.content_type,
                    Some(range_val.as_str()),
                    cors,
                );
                return;
            }
        }
    }

    // 4. Direct streaming CDN pass-through (used for Focus Mode background video and uncached
    //    far-ahead seeks). Streams bytes immediately as they arrive without blocking `read_to_end`.
    let is_video = source_id.starts_with("video::");
    let chunk_size = if is_video {
        VIDEO_CHUNK_BYTES
    } else {
        CDN_CHUNK_BYTES
    };
    let known_total = entry.head_chunk.as_ref().map(|h| h.total_len);
    let bounded = range_header
        .as_deref()
        .and_then(|r| build_bounded_range(r, known_total, chunk_size));

    let effective_range = bounded.as_deref().or(range_header.as_deref());

    let mut last_status: u16 = 502;
    for attempt in 0..3u8 {
        if attempt > 0 {
            thread::sleep(Duration::from_millis(160 * attempt as u64));
        }
        let call_agent = if attempt == 0 {
            agent.clone()
        } else {
            create_agent()
        };

        let upstream_resp = match fetch_upstream_range(
            &call_agent,
            &entry.stream_url,
            &entry.http_headers,
            effective_range,
        ) {
            Ok(r) => r,
            Err(ureq::Error::Status(416, _)) if bounded.is_some() => {
                match fetch_upstream_range(
                    &call_agent,
                    &entry.stream_url,
                    &entry.http_headers,
                    range_header.as_deref(),
                ) {
                    Ok(r) => r,
                    Err(ureq::Error::Status(code, _)) => {
                        let _ = request.respond(Response::empty(StatusCode(code)).with_header(cors));
                        return;
                    }
                    Err(_) => {
                        last_status = 502;
                        continue;
                    }
                }
            }
            Err(ureq::Error::Status(code, _)) if code < 500 => {
                let _ = request.respond(Response::empty(StatusCode(code)).with_header(cors));
                return;
            }
            Err(ureq::Error::Status(code, _)) => {
                last_status = code;
                continue;
            }
            Err(_) => {
                last_status = 502;
                continue;
            }
        };

        let status = upstream_resp.status();
        let content_len = upstream_resp
            .header("Content-Length")
            .and_then(|s| s.parse::<usize>().ok());
        let ct = upstream_resp
            .header("Content-Type")
            .map(|s| s.to_string())
            .or_else(|| entry.content_type.clone())
            .unwrap_or_else(|| if is_video { "video/mp4" } else { "audio/mp4" }.to_string());
        let cr_opt = upstream_resp.header("Content-Range").map(|s| s.to_string());

        let mut headers = vec![
            Header::from_bytes(&b"Access-Control-Allow-Origin"[..], &b"*"[..]).unwrap(),
        ];
        if let Ok(h) = Header::from_bytes(&b"Content-Type"[..], ct.as_bytes()) {
            headers.push(h);
        }
        if let Some(ref cr) = cr_opt {
            if let Ok(h) = Header::from_bytes(&b"Content-Range"[..], cr.as_bytes()) {
                headers.push(h);
            }
        }
        if let Ok(h) = Header::from_bytes(&b"Accept-Ranges"[..], &b"bytes"[..]) {
            headers.push(h);
        }
        if let Ok(h) = Header::from_bytes(&b"Cache-Control"[..], &b"private, max-age=3600"[..]) {
            headers.push(h);
        }

        let reader = std::io::BufReader::with_capacity(32_768, upstream_resp.into_reader());
        let resp = Response::new(StatusCode(status), headers, reader, content_len, None);
        let _ = request.respond(resp);
        return;
    }

    let _ = request.respond(Response::empty(StatusCode(last_status)).with_header(cors));
}

fn handle_local_file(request: tiny_http::Request, path: &Path, cors: Header) {
    let Ok(mut file) = File::open(path) else {
        let _ = request.respond(
            Response::from_string("File not found")
                .with_status_code(404)
                .with_header(cors),
        );
        return;
    };

    let Ok(meta) = file.metadata() else {
        let _ = request.respond(Response::empty(StatusCode(500)).with_header(cors));
        return;
    };
    let file_len = meta.len();
    let content_type = mime_for_path(path);

    let range_header = request
        .headers()
        .iter()
        .find(|h| h.field.equiv("Range"))
        .map(|h| h.value.as_str().to_string());

    let ct_header = Header::from_bytes(&b"Content-Type"[..], content_type.as_bytes()).unwrap();
    let accept_ranges = Header::from_bytes(&b"Accept-Ranges"[..], &b"bytes"[..]).unwrap();

    if let Some(range_val) = range_header {
        if let Some((start, end)) = parse_range(&range_val, file_len) {
            let chunk_len = end - start + 1;
            if file.seek(SeekFrom::Start(start)).is_ok() {
                let reader = file.take(chunk_len);
                let cr_val = format!("bytes {start}-{end}/{file_len}");
                let cr_header =
                    Header::from_bytes(&b"Content-Range"[..], cr_val.as_bytes()).unwrap();
                let resp = Response::new(
                    StatusCode(206),
                    vec![cors, ct_header, accept_ranges, cr_header],
                    reader,
                    Some(chunk_len as usize),
                    None,
                );
                let _ = request.respond(resp);
                return;
            }
        }
    }

    let resp = Response::new(
        StatusCode(200),
        vec![cors, ct_header, accept_ranges],
        file,
        Some(file_len as usize),
        None,
    );
    let _ = request.respond(resp);
}

fn parse_range(header: &str, total: u64) -> Option<(u64, u64)> {
    let spec = header.strip_prefix("bytes=")?;
    let (start_s, end_s) = spec.split_once('-')?;
    if start_s.is_empty() {
        let suffix: u64 = end_s.parse().ok()?;
        if suffix == 0 || total == 0 {
            return None;
        }
        return Some((total.saturating_sub(suffix), total - 1));
    }
    let start: u64 = start_s.parse().ok()?;
    let end: u64 = if end_s.is_empty() {
        total.saturating_sub(1)
    } else {
        end_s.parse::<u64>().ok()?.min(total.saturating_sub(1))
    };
    if start <= end && start < total {
        Some((start, end))
    } else {
        None
    }
}

fn mime_for_path(path: &Path) -> &'static str {
    match path
        .extension()
        .and_then(|e| e.to_str())
        .map(|e| e.to_ascii_lowercase())
        .as_deref()
    {
        Some("mp3") => "audio/mpeg",
        Some("m4a" | "mp4") => "audio/mp4",
        Some("webm") => "audio/webm",
        Some("ogg" | "opus") => "audio/ogg",
        Some("flac") => "audio/flac",
        Some("wav") => "audio/wav",
        _ => "application/octet-stream",
    }
}

const GOOGLE_AUTH_HTML: &str = r##"<!DOCTYPE html>
<html lang="en">
<head>
  <meta charset="UTF-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1.0" />
  <title>Sign in to GlassWave</title>
  <style>
    * { box-sizing: border-box; }
    body {
      margin: 0;
      min-height: 100vh;
      display: grid;
      place-items: center;
      font-family: "Inter", -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif;
      color: #ffffff;
      background:
        radial-gradient(circle at 20% 20%, rgba(29, 185, 84, 0.28), transparent 48%),
        radial-gradient(circle at 82% 76%, rgba(56, 189, 248, 0.22), transparent 52%),
        #090b10;
    }
    .card {
      width: min(420px, 92vw);
      padding: 32px 28px;
      border-radius: 18px;
      background: rgba(16, 20, 28, 0.86);
      border: 1px solid rgba(255, 255, 255, 0.12);
      box-shadow: 0 24px 64px rgba(0, 0, 0, 0.55);
      text-align: center;
    }
    .brand {
      font-size: 1.45rem;
      font-weight: 800;
      letter-spacing: -0.02em;
      margin: 0 0 8px;
    }
    .sub {
      margin: 0 0 24px;
      font-size: 0.92rem;
      line-height: 1.5;
      color: #a7b0be;
    }
    .btn {
      width: 100%;
      display: inline-flex;
      align-items: center;
      justify-content: center;
      gap: 10px;
      padding: 12px 18px;
      border-radius: 999px;
      border: none;
      background: #ffffff;
      color: #111318;
      font-size: 0.95rem;
      font-weight: 700;
      cursor: pointer;
      transition: transform 0.14s ease, opacity 0.14s ease;
    }
    .btn:hover:not(:disabled) { transform: translateY(-1px); }
    .btn:disabled { opacity: 0.6; cursor: default; }
    .status {
      margin-top: 18px;
      font-size: 0.86rem;
      line-height: 1.5;
      color: #a7b0be;
      min-height: 22px;
    }
    .status.ok { color: #34d399; font-weight: 600; }
    .status.err { color: #f87171; }
    code {
      background: rgba(255, 255, 255, 0.1);
      padding: 2px 6px;
      border-radius: 5px;
      font-size: 0.82rem;
    }
  </style>
</head>
<body>
  <div class="card">
    <h1 class="brand">GlassWave Cloud Sync</h1>
    <p class="sub">Sign in with your Google account to sync playlists and recently played songs live between GlassWave Desktop and GlassWave Web.</p>
    <button id="signInBtn" class="btn">
      <svg viewBox="0 0 24 24" width="18" height="18"><path fill="#4285F4" d="M23.49 12.27c0-.79-.07-1.55-.2-2.27H12v4.3h6.45a5.52 5.52 0 0 1-2.39 3.62v3h3.87c2.26-2.08 3.56-5.15 3.56-8.65z"/><path fill="#34A853" d="M12 24c3.24 0 5.95-1.07 7.93-2.9l-3.87-3c-1.07.72-2.45 1.15-4.06 1.15-3.12 0-5.77-2.11-6.72-4.95H1.28v3.09A12 12 0 0 0 12 24z"/><path fill="#FBBC05" d="M5.28 14.3A7.2 7.2 0 0 1 4.9 12c0-.8.14-1.57.38-2.3V6.61H1.28A12 12 0 0 0 0 12c0 1.94.46 3.77 1.28 5.39l4-3.09z"/><path fill="#EA4335" d="M12 4.75c1.76 0 3.34.61 4.58 1.8l3.44-3.44C17.95 1.19 15.24 0 12 0A12 12 0 0 0 1.28 6.61l4 3.09c.95-2.84 3.6-4.95 6.72-4.95z"/></svg>
      <span>Continue with Google</span>
    </button>
    <div id="status" class="status"></div>
  </div>
  <script type="module">
    import { initializeApp } from "https://www.gstatic.com/firebasejs/11.0.1/firebase-app.js";
    import { getAuth, GoogleAuthProvider, signInWithPopup } from "https://www.gstatic.com/firebasejs/11.0.1/firebase-auth.js";

    const firebaseConfig = {
      projectId: "gen-lang-client-0791920996",
      appId: "1:744714275796:web:b90394458209327e25e441",
      apiKey: "AIzaSyB5Uoi7yuGytU9plkrijRVLXrEIDawmkB4",
      authDomain: "gen-lang-client-0791920996.firebaseapp.com",
      storageBucket: "gen-lang-client-0791920996.firebasestorage.app",
      messagingSenderId: "744714275796"
    };

    const session = new URLSearchParams(window.location.search).get("session") || "";
    const btn = document.getElementById("signInBtn");
    const statusEl = document.getElementById("status");
    const app = initializeApp(firebaseConfig);
    const auth = getAuth(app);

    btn.addEventListener("click", async () => {
      btn.disabled = true;
      statusEl.className = "status";
      statusEl.textContent = "Opening Google Sign-In...";
      try {
        const provider = new GoogleAuthProvider();
        provider.setCustomParameters({ prompt: "select_account" });
        const result = await signInWithPopup(auth, provider);
        const cred = GoogleAuthProvider.credentialFromResult(result);
        const resp = await fetch("/auth/callback", {
          method: "POST",
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify({
            session,
            idToken: cred?.idToken || null,
            accessToken: cred?.accessToken || null
          })
        });
        if (!resp.ok) throw new Error("Failed to send credentials back to GlassWave.");
        statusEl.className = "status ok";
        statusEl.textContent = "Signed in! You can close this tab and return to GlassWave.";
        setTimeout(() => { try { window.close(); } catch {} }, 1200);
      } catch (err) {
        btn.disabled = false;
        statusEl.className = "status err";
        if (err?.code === "auth/unauthorized-domain") {
          statusEl.innerHTML = "Add <code>localhost</code> in Firebase Console → Authentication → Settings → Authorized domains, then try again.";
        } else if (err?.code === "auth/popup-closed-by-user") {
          statusEl.textContent = "Sign-in popup was closed. Click the button to try again.";
        } else {
          statusEl.textContent = err?.message || String(err);
        }
      }
    });
  </script>
</body>
</html>
"##;
