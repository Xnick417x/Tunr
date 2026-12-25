use crate::link::Link;

#[derive(Clone, Debug, PartialEq)]
pub struct Item;

pub fn parse(_host: &str, _path: &str, _query: &str) -> Option<Link> {
    None
}
