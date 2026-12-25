use std::collections::HashSet;

use crate::model::{self, Card, Target, Thumb, Track};
use crate::ytm;

pub const LIKE_GAP: std::time::Duration = std::time::Duration::from_millis(400);

// The page types, cut out of the desktop backend by build.rs.
include!(concat!(env!("OUT_DIR"), "/pages.rs"));
