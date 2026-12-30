//! Search server-sort fallback chains and local fallback sort options for the Android host.
use crate::{
    put_int, put_text,
    wire::{flag, Reader},
};

fn server_fallback_chain(requested: &str) -> &'static [&'static str] {
    match requested {
        "OLDEST" => &["NEWEST", "RELEVANCE"],
        "LIKES" => &["RATING", "POPULAR", "VIEWS"],
        "RATING" => &["LIKES", "POPULAR", "VIEWS"],
        "VIEWS" => &["POPULAR", "TRENDING", "LIKES"],
        "POPULAR" => &["VIEWS", "TRENDING", "LIKES", "RATING"],
        "TRENDING" => &["POPULAR", "VIEWS", "NEWEST"],
        "DURATION" => &["RELEVANCE", "NEWEST"],
        "NEWEST" => &["RELEVANCE"],
        "RELEVANCE" => &["NEWEST"],
        "RANDOM" => &["RELEVANCE", "NEWEST"],
        _ => &[],
    }
}

fn server_sort(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let requested = r.text()?;
    if requested.is_empty() {
        return None;
    }
    let native = r.strings()?;
    r.finish()?;
    let chosen = if native.is_empty() {
        if requested == "DEFAULT" {
            "RELEVANCE"
        } else {
            requested
        }
    } else if requested == "DEFAULT" {
        native[0]
    } else if native.contains(&requested) {
        requested
    } else {
        server_fallback_chain(requested)
            .iter()
            .copied()
            .find(|candidate| native.contains(candidate))
            .unwrap_or(native[0])
    };
    let mut out = Vec::new();
    put_text(&mut out, chosen);
    Some(out)
}

fn local_fallback(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let include_duration = flag(&mut r)?;
    let native = r.strings()?;
    r.finish()?;
    let candidates: &[&str] = if include_duration {
        &["NEWEST", "OLDEST", "VIEWS", "LIKES", "RATING", "DURATION"]
    } else {
        &["NEWEST", "OLDEST", "VIEWS", "LIKES", "RATING"]
    };
    let filtered: Vec<&str> = candidates
        .iter()
        .copied()
        .filter(|sort| !native.contains(sort))
        .collect();
    let mut out = Vec::new();
    put_int(&mut out, filtered.len() as i32);
    for sort in filtered {
        put_text(&mut out, sort);
    }
    Some(out)
}

pub(crate) fn run(data: &[u8]) -> Option<Vec<u8>> {
    let mut r = Reader(data);
    match r.text()? {
        "SERVER_SORT" => server_sort(r),
        "LOCAL_FALLBACK" => local_fallback(r),
        _ => None,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn server_frame(requested: &str, native: &[&str]) -> Vec<u8> {
        let mut data = Vec::new();
        put_text(&mut data, "SERVER_SORT");
        put_text(&mut data, requested);
        put_int(&mut data, native.len() as i32);
        for sort in native {
            put_text(&mut data, sort);
        }
        data
    }

    fn local_frame(include_duration: bool, native: &[&str]) -> Vec<u8> {
        let mut data = Vec::new();
        put_text(&mut data, "LOCAL_FALLBACK");
        put_int(&mut data, i32::from(include_duration));
        put_int(&mut data, native.len() as i32);
        for sort in native {
            put_text(&mut data, sort);
        }
        data
    }

    fn read_text(bytes: Vec<u8>) -> String {
        let mut r = Reader(&bytes);
        let value = r.text().expect("text").to_owned();
        assert!(r.finish().is_some());
        value
    }

    fn read_texts(bytes: Vec<u8>) -> Vec<String> {
        let mut r = Reader(&bytes);
        let count = r.int().expect("count") as usize;
        let items = (0..count)
            .map(|_| r.text().expect("item").to_owned())
            .collect();
        assert!(r.finish().is_some());
        items
    }

    #[test]
    fn server_sort_handles_empty_default_exact_and_all_fallback_chains() {
        assert_eq!(
            read_text(run(&server_frame("DEFAULT", &[])).unwrap()),
            "RELEVANCE"
        );
        assert_eq!(
            read_text(run(&server_frame("LIKES", &[])).unwrap()),
            "LIKES"
        );
        assert_eq!(
            read_text(run(&server_frame("DEFAULT", &["POPULAR", "NEWEST"])).unwrap()),
            "POPULAR",
        );
        assert_eq!(
            read_text(run(&server_frame("RATING", &["NEWEST", "RATING"])).unwrap()),
            "RATING",
        );
        for (requested, native, expected) in [
            ("OLDEST", &["VIEWS", "NEWEST", "RELEVANCE"][..], "NEWEST"),
            ("OLDEST", &["VIEWS", "RELEVANCE"], "RELEVANCE"),
            ("LIKES", &["VIEWS", "POPULAR", "RATING"], "RATING"),
            ("LIKES", &["VIEWS", "POPULAR"], "POPULAR"),
            ("LIKES", &["VIEWS"], "VIEWS"),
            ("RATING", &["POPULAR", "LIKES"], "LIKES"),
            ("VIEWS", &["LIKES", "TRENDING", "POPULAR"], "POPULAR"),
            ("VIEWS", &["LIKES", "TRENDING"], "TRENDING"),
            (
                "POPULAR",
                &["RATING", "LIKES", "TRENDING", "VIEWS"],
                "VIEWS",
            ),
            ("POPULAR", &["RATING", "LIKES"], "LIKES"),
            ("TRENDING", &["NEWEST", "VIEWS", "POPULAR"], "POPULAR"),
            ("DURATION", &["NEWEST", "RELEVANCE"], "RELEVANCE"),
            ("NEWEST", &["LIKES", "RELEVANCE"], "RELEVANCE"),
            ("RELEVANCE", &["LIKES", "NEWEST"], "NEWEST"),
            ("RANDOM", &["LIKES", "NEWEST", "RELEVANCE"], "RELEVANCE"),
            ("UNKNOWN", &["VIEWS", "NEWEST"], "VIEWS"),
        ] {
            assert_eq!(
                read_text(run(&server_frame(requested, native)).unwrap()),
                expected,
                "requested={requested}, native={native:?}",
            );
        }
    }

    #[test]
    fn local_fallback_filters_native_sorts_and_duration_flag() {
        assert_eq!(
            read_texts(run(&local_frame(false, &["NEWEST", "RATING"])).unwrap()),
            vec!["OLDEST", "VIEWS", "LIKES"],
        );
        assert_eq!(
            read_texts(run(&local_frame(true, &["OLDEST", "DURATION"])).unwrap()),
            vec!["NEWEST", "VIEWS", "LIKES", "RATING"],
        );
        assert_eq!(
            read_texts(run(&local_frame(true, &["RELEVANCE"])).unwrap()),
            vec!["NEWEST", "OLDEST", "VIEWS", "LIKES", "RATING", "DURATION"],
        );
    }

    #[test]
    fn rejects_invalid_command_empty_sort_and_trailing_bytes() {
        let mut unknown = Vec::new();
        put_text(&mut unknown, "UNKNOWN");
        assert_eq!(run(&unknown), None);

        assert_eq!(run(&server_frame("", &["NEWEST"])), None);

        let mut trailing = server_frame("NEWEST", &["NEWEST"]);
        trailing.push(0);
        assert_eq!(run(&trailing), None);

        let mut bad_flag = local_frame(false, &[]);
        let flag_offset = 4 + "LOCAL_FALLBACK".len();
        bad_flag[flag_offset..flag_offset + 4].copy_from_slice(&2_i32.to_be_bytes());
        assert_eq!(run(&bad_flag), None);

        let mut op_frame = server_frame("OLDEST", &["RELEVANCE"]);
        assert_eq!(
            read_text(crate::run_operation(878, &mut op_frame, 0, 0, false).unwrap()),
            "RELEVANCE",
        );
    }
}
