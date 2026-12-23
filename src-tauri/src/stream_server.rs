use std::fs::File;
use std::io::{Read, Seek, SeekFrom};
use std::path::Path;
use std::thread;
use tiny_http::{Header, Method, Response, Server, StatusCode};

/// Starts a tiny localhost Range-aware HTTP server with CORS enabled
/// so Web Audio API AnalyserNode can run real-time FFT on local & cached tracks.
pub fn start_audio_server() -> u16 {
    let server = Server::http("127.0.0.1:0").expect("Failed to bind local audio server");
    let port = server
        .server_addr()
        .to_ip()
        .expect("Local server IP")
        .port();

    thread::spawn(move || {
        for request in server.incoming_requests() {
            thread::spawn(move || handle_request(request));
        }
    });

    port
}

fn handle_request(request: tiny_http::Request) {
    let cors = Header::from_bytes(&b"Access-Control-Allow-Origin"[..], &b"*"[..]).unwrap();

    if request.method() == &Method::Options {
        let resp = Response::empty(StatusCode(204)).with_header(cors);
        let _ = request.respond(resp);
        return;
    }

    let url = request.url().to_string();
    let Some(query) = url.split_once("?path=").map(|(_, q)| q) else {
        let _ = request.respond(Response::from_string("Missing path").with_status_code(400).with_header(cors));
        return;
    };

    let Ok(decoded_path) = urlencoding::decode(query) else {
        let _ = request.respond(Response::from_string("Bad path encoding").with_status_code(400).with_header(cors));
        return;
    };

    let path = Path::new(decoded_path.as_ref());
    let Ok(mut file) = File::open(path) else {
        let _ = request.respond(Response::from_string("File not found").with_status_code(404).with_header(cors));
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
                let cr_header = Header::from_bytes(&b"Content-Range"[..], cr_val.as_bytes()).unwrap();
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
