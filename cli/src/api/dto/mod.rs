mod network;
mod system;
mod targets;

pub use network::*;
pub use system::*;
pub use targets::*;

pub(super) fn default_true() -> bool {
    true
}
