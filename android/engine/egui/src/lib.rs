pub use emath::{Pos2, Rect, pos2};

#[derive(Clone, Default)]
pub struct Context;

impl Context {
    pub fn request_repaint(&self) {}
}

#[derive(Clone, Debug, PartialEq)]
pub enum Event {
    Copy,
    Paste(String),
    Text(String),
}
