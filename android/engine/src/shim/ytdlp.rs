// When a googlevideo address stops working (Unix time, s), as the desktop's yt-dlp part reads it.
pub fn expires(url: &str) -> Option<u64> {
    url::Url::parse(url).ok()?.query_pairs().find(|(k, _)| k == "expire")?.1.parse().ok()
}
