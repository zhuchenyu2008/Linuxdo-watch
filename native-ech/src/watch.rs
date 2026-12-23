//! Aggregate diagnostics for watch testing. Never retain a URL, topic ID,
//! response body, user, IP address, request header or cookie.
use crate::{doh::DohResolver, net_bind, proxy::GatewayRouteMode};
use http::{HeaderMap, Request, StatusCode};
use parking_lot::Mutex;
use serde::Serialize;

#[derive(Default, Clone, Serialize)]
pub(crate) struct Snapshot {
    resolver: &'static str,
    #[serde(rename = "echName")]
    ech_name: &'static str,
    #[serde(rename = "aCount")]
    a_count: usize,
    list: u16,
    detail: u16,
    challenge: bool,
}

pub(crate) struct Reading {
    generation: u64,
    detail: bool,
}

static LAST: Mutex<Option<(u64, Snapshot)>> = Mutex::new(None);

pub(crate) fn identify<B>(host: &str, req: &Request<B>, mode: &GatewayRouteMode) -> Option<Reading> {
    if host != "linux.do" || req.method() != http::Method::GET
        || !matches!(mode, GatewayRouteMode::EchDirect) { return None; }
    let path = req.uri().path();
    let detail = path.starts_with("/t/") && path.ends_with(".json");
    if !detail && !matches!(path, "/latest.json" | "/top.json" | "/new.json" | "/unread.json") {
        return None;
    }
    Some(Reading { generation: net_bind::network_gen(), detail })
}

pub(crate) fn record(key: Reading, status: StatusCode, headers: &HeaderMap) {
    let mut guard = LAST.lock();
    if net_bind::network_gen() != key.generation { return; }
    if guard.as_ref().map(|(g, _)| *g) != Some(key.generation) {
        *guard = Some((key.generation, Snapshot::default()));
    }
    if let Some((_, data)) = guard.as_mut() {
        if key.detail { data.detail = status.as_u16(); } else { data.list = status.as_u16(); }
        data.challenge = headers.get("cf-mitigated").is_some_and(|v| v == "challenge");
    }
}

pub(crate) fn snapshot(doh: &DohResolver) -> Snapshot {
    let mut data = LAST.lock().as_ref().filter(|(g, _)| *g == net_bind::network_gen())
        .map(|(_, data)| data.clone()).unwrap_or_default();
    if let Some((resolver, name, count)) = *doh.bootstrap_provider.lock() {
        data.resolver = resolver;
        data.ech_name = name;
        data.a_count = count;
    }
    data
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn distinguish_reads_from_mutations_and_other_routes() {
        let mode = GatewayRouteMode::EchDirect;
        let req = Request::get("/t/42.json?track_visit=true").body(()).unwrap();
        assert!(identify("linux.do", &req, &mode).unwrap().detail);
        assert!(identify("other.test", &req, &mode).is_none());
        assert!(identify("linux.do", &Request::post("/t/42.json").body(()).unwrap(), &mode).is_none());
        assert!(identify("linux.do", &Request::get("/latest.json?page=1").body(()).unwrap(), &mode).is_some());
        assert!(identify("linux.do", &Request::get("/session/current.json").body(()).unwrap(), &mode).is_none());
    }
}
