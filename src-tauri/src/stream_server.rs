use std::collections::HashMap;
use std::fs::File;
use std::io::{Read, Seek, SeekFrom};
use std::path::Path;
use std::sync::{Arc, Mutex};
use std::thread;
use std::time::{Duration, Instant};
use tiny_http::{Header, Method, Response, Server, StatusCode};

const HEAD_PREBUFFER_BYTES: usize = 393_216; // 384 KB instant-start RAM buffer

#[derive(Debug, Clone)]
pub struct HeadChunk {
    pub data: Arc<Vec<u8>>,
    pub total_len: u64,
    pub content_type: String,
}

#[derive(Debug, Clone)]
pub struct UpstreamEntry {
    pub stream_url: String,
    pub content_type: Option<String>,
    pub http_headers: HashMap<String, String>,
    pub head_chunk: Option<HeadChunk>,
    pub expires_at: Instant,
}

pub type StreamRegistry = Arc<Mutex<HashMap<String, UpstreamEntry>>>;

pub fn new_stream_registry() -> StreamRegistry {
    Arc::new(Mutex::new(HashMap::new()))
}

pub fn create_agent() -> ureq::Agent {
    ureq::AgentBuilder::new()
        .timeout_connect(Duration::from_secs(8))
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
        map.insert(
            source_id.to_string(),
            UpstreamEntry {
                stream_url,
                content_type,
                http_headers,
                head_chunk: None,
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

/// Pre-buffers the first 384 KB of a prefetched track into RAM so switching to it
/// starts audio playback in <1 ms with zero CDN TLS handshake delay.
pub fn warm_head_chunk(agent: &ureq::Agent, registry: &StreamRegistry, source_id: &str) {
    let Some(entry) = get_upstream(registry, source_id) else {
        return;
    };
    if entry.head_chunk.is_some() {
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

/// Starts a tiny localhost Range-aware HTTP server with CORS enabled
/// and pooled HTTP keep-alive connections for instant remote & local streaming.
pub fn start_audio_server(registry: StreamRegistry, agent: ureq::Agent) -> u16 {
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
            thread::spawn(move || handle_request(request, reg, ag));
        }
    });

    port
}

fn handle_request(request: tiny_http::Request, registry: StreamRegistry, agent: ureq::Agent) {
    let cors = Header::from_bytes(&b"Access-Control-Allow-Origin"[..], &b"*"[..]).unwrap();

    if request.method() == &Method::Options {
        let resp = Response::empty(StatusCode(204)).with_header(cors);
        let _ = request.respond(resp);
        return;
    }

    let url = request.url().to_string();
    if let Some(encoded_id) = url.split_once("/proxy?id=").map(|(_, q)| q) {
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

    if let Some(encoded_path) = url.split_once("/stream?path=").map(|(_, q)| q) {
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

    // Instant RAM fast-path for initial range requests when head_chunk is pre-buffered
    if let (Some(ref hc), Some(ref range_val)) = (&entry.head_chunk, &range_header) {
        if let Some((start, end)) = parse_range(range_val, hc.total_len) {
            let cached_len = hc.data.len() as u64;
            if start < cached_len {
                let serve_end = end.min(cached_len - 1);
                let slice = hc.data[(start as usize)..=(serve_end as usize)].to_vec();
                let cr_val = format!("bytes {start}-{serve_end}/{}", hc.total_len);
                let mut resp = Response::from_data(slice)
                    .with_status_code(StatusCode(206))
                    .with_header(cors);
                if let Ok(h) = Header::from_bytes(&b"Content-Type"[..], hc.content_type.as_bytes()) {
                    resp = resp.with_header(h);
                }
                if let Ok(h) = Header::from_bytes(&b"Content-Range"[..], cr_val.as_bytes()) {
                    resp = resp.with_header(h);
                }
                if let Ok(h) = Header::from_bytes(&b"Accept-Ranges"[..], &b"bytes"[..]) {
                    resp = resp.with_header(h);
                }
                let _ = request.respond(resp);
                return;
            }
        }
    }

    let mut req = agent.get(&entry.stream_url);
    for (k, v) in &entry.http_headers {
        let lower = k.to_ascii_lowercase();
        if lower == "range" || lower == "host" || lower == "accept-encoding" {
            continue;
        }
        req = req.set(k, v);
    }
    if let Some(range) = range_header {
        req = req.set("Range", &range);
    }

    let upstream_resp = match req.call() {
        Ok(r) => r,
        Err(ureq::Error::Status(code, _)) => {
            let _ = request.respond(Response::empty(StatusCode(code)).with_header(cors));
            return;
        }
        Err(_) => {
            let _ = request.respond(Response::empty(StatusCode(502)).with_header(cors));
            return;
        }
    };

    let status = upstream_resp.status();
    let content_len = upstream_resp
        .header("Content-Length")
        .and_then(|s| s.parse::<usize>().ok());

    let mut headers = vec![cors];
    let ct = upstream_resp
        .header("Content-Type")
        .map(|s| s.to_string())
        .or(entry.content_type)
        .unwrap_or_else(|| "audio/mp4".to_string());
    if let Ok(h) = Header::from_bytes(&b"Content-Type"[..], ct.as_bytes()) {
        headers.push(h);
    }
    if let Some(cr) = upstream_resp.header("Content-Range") {
        if let Ok(h) = Header::from_bytes(&b"Content-Range"[..], cr.as_bytes()) {
            headers.push(h);
        }
    }
    if let Ok(h) = Header::from_bytes(&b"Accept-Ranges"[..], &b"bytes"[..]) {
        headers.push(h);
    }

    let reader = upstream_resp.into_reader();
    let resp = Response::new(StatusCode(status), headers, reader, content_len, None);
    let _ = request.respond(resp);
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
