//! Import-free WebAssembly. The isolated worker owns the input/output buffer.
//! The guest has no access to sockets, files or host callbacks.
#![allow(dead_code)]
mod asmr100;
mod books;
mod browse;
mod dom;
mod gallery;
mod hitomi;
mod linovelib;
mod natural;
mod recommend;
mod search;
mod site_frames;
mod site_ops;
mod sites;
mod sitespi;
mod text;
mod video;
mod wire;
use site_frames::*;
use std::cell::RefCell;

mod network {
    use crate::wire::{flag, Reader};
    mod lease;
    mod response;

    pub fn run(kind: i32, data: &[u8]) -> Option<Vec<u8>> {
        match kind {
            642 => lease::select(Reader(data)),
            643 => lease::transition(Reader(data)),
            644 | 645 => response::markers(kind, Reader(data)),
            _ => None,
        }
    }
}
#[path = "media/unscramble.rs"]
mod unscramble;

fn run(kind: i32, data: &mut [u8], arg: i64, limit: i32, asc: bool) -> Option<Vec<u8>> {
    match kind {
        5 => natural::order(data),
        10..=12 | 18..=19 | 26..=29 | 90..=93 => search::run(kind, data),
        13..=15 | 47..=49 => sites::run(kind, data),
        16..=17 => browse::run(kind, data),
        642..=645 => network::run(kind, data),
        744 => unscramble::run(&mut wire::Reader(data)),
        840..=846 => text::run(kind, data),
        _ => site_ops::run(kind, data, arg, limit, asc),
    }
}

thread_local! { static BUFFER: RefCell<Vec<u8>> = const { RefCell::new(Vec::new()) }; }

#[no_mangle]
pub extern "C" fn reserve(n: u32) -> u32 {
    if n as usize > MAX_BYTES {
        return 0;
    }
    BUFFER.with_borrow_mut(|v| {
        v.resize(n as usize, 0);
        v.as_ptr() as u32
    })
}

// Upper 32 bits are the address in linear memory. Zero denotes no parse result.
#[no_mangle]
pub extern "C" fn parse(kind: i32, arg: i64, limit: i32, asc: i32) -> u64 {
    BUFFER.with_borrow_mut(|v| {
        let Some(result) = run(kind, v.as_mut_slice(), arg, limit, asc != 0) else {
            return 0;
        };
        if result.len() > MAX_BYTES {
            return 0;
        }
        *v = result;
        (v.as_ptr() as u64) << 32 | v.len() as u64
    })
}
