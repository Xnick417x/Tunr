//! Tunr hands its sound over at the rate a TV takes it, so nothing is converted here.

pub type SampleRate = std::num::NonZero<u32>;
pub type ChannelCount = std::num::NonZero<u16>;

pub trait Source: Iterator<Item = f32> {}

pub mod source {
    use super::{ChannelCount, SampleRate, Source};

    pub struct UniformSourceIterator<S>(S);

    impl<S: Source> UniformSourceIterator<S> {
        pub fn new(source: S, _: ChannelCount, _: SampleRate) -> Self {
            Self(source)
        }
    }

    impl<S: Source> Iterator for UniformSourceIterator<S> {
        type Item = f32;

        fn next(&mut self) -> Option<f32> {
            self.0.next()
        }
    }
}
