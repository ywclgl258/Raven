//! Site parser dispatch shared by the pinned baseline and the downloadable worker.
use crate::{asmr100, books, gallery, hitomi, linovelib, sitespi, video};

pub(crate) fn run(
    kind: i32,
    data: &mut [u8],
    argument: i64,
    limit: i32,
    ascending: bool,
) -> Option<Vec<u8>> {
    match kind {
        1 => hitomi::page(data, usize::try_from(argument).ok()?, limit, ascending),
        2 | 3 => asmr100::authors(data, if kind == 2 { "va:" } else { "circle:" }),
        4 if argument >= 0 => linovelib::catalog(data, argument),
        30 => asmr100::tags(data),
        31 => asmr100::tracks(data),
        32 => asmr100::feed::plan(data),
        33 => asmr100::works::page(data),
        34 => asmr100::next_origin(data),
        35..=39 => asmr100::catalog::run(kind, data),
        44 => asmr100::works::detail(data),
        45 => asmr100::works::description(data),
        46 => asmr100::track_tree::parse(data),
        100..=199 | 420..=429 => video::run(kind, data),
        200..=299 => gallery::run(kind, data),
        318 => hitomi::sorted_ids(data.to_vec()),
        319 => hitomi::node_lookup(data, argument as u32),
        300..=317 | 320..=399 => books::run(kind, data),
        847..=849 => sitespi::run(kind, data),
        _ => None,
    }
}
