// The app has no Last.fm; the lyrics use only this part of the desktop's file.
pub(crate) fn unmask_text(masked: &[u8], pad: &[u8]) -> Option<String> {
    String::from_utf8(masked.iter().zip(pad).map(|(a, b)| a ^ b).collect()).ok()
}
